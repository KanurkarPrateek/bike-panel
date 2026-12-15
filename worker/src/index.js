/**
 * Bike Panel build server.
 *
 *   POST /build          body = rider settings JSON  ->  { id }
 *   GET  /status/:id                                 ->  { state: queued|in_progress|done|failed, url? }
 *
 * It starts the build-apk GitHub Actions workflow with a random id and the settings, then reports on
 * that run. The settings are fully checked again inside the build (tools/generate.py); here we only
 * keep obvious junk and floods out.
 */
const json = (body, status, origin) =>
  new Response(status === 204 ? null : JSON.stringify(body), {
    status,
    headers: {
      "content-type": "application/json",
      "access-control-allow-origin": origin || "null",
      "access-control-allow-methods": "GET,POST,OPTIONS",
      "access-control-allow-headers": "content-type",
      "cache-control": "no-store",
      vary: "origin",
    },
  });

export default {
  async fetch(req, env) {
    const url = new URL(req.url);
    const allowed = env.ALLOWED_ORIGINS.split(",").map(s => s.trim());
    const origin = allowed.includes(req.headers.get("origin")) ? req.headers.get("origin") : null;

    if (req.method === "OPTIONS") return json({}, 204, origin);
    if (req.method === "POST" && url.pathname === "/build") return startBuild(req, env, origin);
    const m = url.pathname.match(/^\/status\/([a-z0-9]{12,32})$/);
    if (req.method === "GET" && m) return status(m[1], env, origin);
    return json({ error: "Not found" }, 404, origin);
  },
};

async function startBuild(req, env, origin) {
  if (!origin) return json({ error: "Builds can only be started from the studio." }, 403, origin);

  const text = await req.text();
  if (text.length > 8000) return json({ error: "Settings are too large." }, 413, origin);
  let settings;
  try { settings = JSON.parse(text); } catch { return json({ error: "Settings aren't valid." }, 400, origin); }
  if (!settings || typeof settings !== "object" || Array.isArray(settings) || settings.app !== "bike-panel")
    return json({ error: "Settings aren't valid." }, 400, origin);

  // Rate limits: per IP and overall, per clock hour.
  const hour = Math.floor(Date.now() / 3600000);
  const ip = req.headers.get("cf-connecting-ip") || "unknown";
  const ipKey = `ip:${hour}:${ip}`, allKey = `all:${hour}`;
  const [ipCount, allCount] = await Promise.all([env.LIMITS.get(ipKey), env.LIMITS.get(allKey)]);
  if (+ipCount >= +env.MAX_BUILDS_PER_IP_PER_HOUR)
    return json({ error: "You've started a few builds already. Try again in an hour." }, 429, origin);
  if (+allCount >= +env.MAX_BUILDS_PER_HOUR)
    return json({ error: "Lots of riders are building right now. Try again in a little while." }, 429, origin);

  const id = crypto.randomUUID().replace(/-/g, "").slice(0, 20);
  const b64 = btoa(String.fromCharCode(...new TextEncoder().encode(text)));
  const r = await gh(env, `/actions/workflows/${env.WORKFLOW}/dispatches`, {
    method: "POST",
    body: JSON.stringify({ ref: "main", inputs: { build_id: id, settings: b64 } }),
  });
  if (!r.ok) {
    console.log("dispatch failed", r.status, (await r.text()).slice(0, 300));
    return json({ error: "The build service is unavailable. Try again later." }, 502, origin);
  }

  await Promise.all([
    env.LIMITS.put(ipKey, String(+ipCount + 1), { expirationTtl: 7200 }),
    env.LIMITS.put(allKey, String(+allCount + 1), { expirationTtl: 7200 }),
    env.LIMITS.put(`build:${id}`, String(Date.now()), { expirationTtl: 86400 }),
  ]);
  return json({ id }, 202, origin);
}

async function status(id, env, origin) {
  const startedAt = await env.LIMITS.get(`build:${id}`);
  if (!startedAt) return json({ state: "unknown" }, 404, origin);

  const r = await gh(env, `/actions/workflows/${env.WORKFLOW}/runs?event=workflow_dispatch&per_page=60`);
  if (!r.ok) return json({ state: "queued" }, 200, origin);
  const run = (await r.json()).workflow_runs.find(w => w.display_title === `build ${id}`);

  if (!run) {
    // GitHub can take a little while to list a new run.
    return json({ state: Date.now() - +startedAt > 5 * 60000 ? "failed" : "queued" }, 200, origin);
  }
  if (run.status !== "completed") return json({ state: run.status === "in_progress" ? "in_progress" : "queued" }, 200, origin);
  if (run.conclusion !== "success") return json({ state: "failed" }, 200, origin);
  return json({
    state: "done",
    url: `https://github.com/${env.REPO}/releases/download/build-${id}/bike-panel-${id}.apk`,
  }, 200, origin);
}

function gh(env, path, init = {}) {
  return fetch(`https://api.github.com/repos/${env.REPO}${path}`, {
    ...init,
    headers: {
      authorization: `Bearer ${env.GH_TOKEN}`,
      accept: "application/vnd.github+json",
      "x-github-api-version": "2022-11-28",
      "user-agent": "bike-panel-builder",
      ...(init.body ? { "content-type": "application/json" } : {}),
    },
  });
}
