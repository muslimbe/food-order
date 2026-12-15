// Jarvis relay: an MCP server for Claude (Claude Duet) that passes tool calls
// to the Jarvis app on the user's phone. No dependencies: Node 18+ only.
//
//   Claude ──HTTPS + OAuth──>  /mcp  ──queue──>  /phone/poll  <──long-poll── phone
//                                     <─result── /phone/result <──────────── phone
//
// Settings (environment variables, never in the repository):
//   JARVIS_PASSWORD   password you type once when connecting Claude (12+ characters)
//   JARVIS_PHONE_KEY  key you type into the Jarvis app on the phone (24+ characters)
//   PUBLIC_URL        public https address of this server (Render sets RENDER_EXTERNAL_URL itself)
//   PORT              port to listen on (hosts set this)

import http from "node:http";
import crypto from "node:crypto";
import { PHONE_TOOLS, STATUS_TOOL, INSTRUCTIONS } from "./tools.js";

const PASSWORD = process.env.JARVIS_PASSWORD || "";
const PHONE_KEY = process.env.JARVIS_PHONE_KEY || "";
const PORT = Number(process.env.PORT || 8787);
const FIXED_URL = (process.env.PUBLIC_URL || process.env.RENDER_EXTERNAL_URL || "").replace(/\/+$/, "");

if (PASSWORD.length < 12 || PHONE_KEY.length < 24) {
  console.error("Set JARVIS_PASSWORD (12+ characters) and JARVIS_PHONE_KEY (24+ characters) before starting.");
  process.exit(1);
}

// Tokens are signed, not stored, so a restart (or a free host waking up) keeps you connected.
// Changing either secret signs everyone out.
const SIGNING_KEY = crypto.createHash("sha256").update("jarvis-relay-v1\0" + PASSWORD + "\0" + PHONE_KEY).digest();

const SUPPORTED_VERSIONS = ["2025-11-25", "2025-06-18", "2025-03-26"];
const ACCESS_TTL = 60 * 60; // seconds
const REFRESH_TTL = 90 * 24 * 60 * 60;
const CODE_TTL = 5 * 60;

// ---------- small helpers ----------

const b64u = (buf) => Buffer.from(buf).toString("base64url");
const now = () => Math.floor(Date.now() / 1000);

function sign(payload) {
  const body = b64u(JSON.stringify(payload));
  const mac = b64u(crypto.createHmac("sha256", SIGNING_KEY).update(body).digest());
  return `${body}.${mac}`;
}

function verify(token, type) {
  if (typeof token !== "string") return null;
  const [body, mac] = token.split(".");
  if (!body || !mac) return null;
  const want = crypto.createHmac("sha256", SIGNING_KEY).update(body).digest();
  const got = Buffer.from(mac, "base64url");
  if (got.length !== want.length || !crypto.timingSafeEqual(got, want)) return null;
  let payload;
  try { payload = JSON.parse(Buffer.from(body, "base64url").toString()); } catch { return null; }
  if (payload.t !== type) return null;
  if (payload.exp && payload.exp < now()) return null;
  return payload;
}

function sameSecret(a, b) {
  const x = crypto.createHash("sha256").update(String(a)).digest();
  const y = crypto.createHash("sha256").update(String(b)).digest();
  return crypto.timingSafeEqual(x, y);
}

function baseUrl(req) {
  if (FIXED_URL) return FIXED_URL;
  const proto = (req.headers["x-forwarded-proto"] || "http").split(",")[0].trim();
  return `${proto}://${req.headers["x-forwarded-host"] || req.headers.host}`;
}

function send(res, status, body, headers = {}) {
  const isJson = body !== undefined && typeof body !== "string";
  res.writeHead(status, {
    "Content-Type": isJson ? "application/json" : "text/html; charset=utf-8",
    "Cache-Control": "no-store",
    ...headers,
  });
  res.end(body === undefined ? "" : isJson ? JSON.stringify(body) : body);
}

function readBody(req, limit = 256 * 1024) {
  return new Promise((resolve, reject) => {
    let size = 0;
    const chunks = [];
    req.on("data", (c) => {
      size += c.length;
      if (size > limit) { reject(new Error("too large")); req.destroy(); return; }
      chunks.push(c);
    });
    req.on("end", () => resolve(Buffer.concat(chunks).toString()));
    req.on("error", reject);
  });
}

function parseForm(text) {
  return Object.fromEntries(new URLSearchParams(text));
}

const esc = (s) => String(s ?? "").replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" })[c]);

function bearer(req) {
  const h = req.headers.authorization || "";
  return h.startsWith("Bearer ") ? h.slice(7).trim() : null;
}

// ---------- login rate limit ----------

const failures = new Map(); // ip -> { count, until }
function loginBlocked(ip) {
  const f = failures.get(ip);
  return f && f.count >= 5 && f.until > Date.now();
}
function loginFailed(ip) {
  const f = failures.get(ip) || { count: 0, until: 0 };
  f.count += 1;
  f.until = Date.now() + 15 * 60 * 1000;
  failures.set(ip, f);
}
// The last entry is the one our own proxy (Render or Caddy) added; earlier ones come from the client and can be faked.
const clientIp = (req) => (req.headers["x-forwarded-for"] || req.socket.remoteAddress || "").split(",").pop().trim();

// ---------- the phone link ----------

const phone = {
  lastSeen: 0,
  waiter: null, // the phone's open poll response
  queue: [], // jobs waiting for the phone
  jobs: new Map(), // id -> { resolve, timer }
};

const phoneOnline = () => phone.waiter !== null || Date.now() - phone.lastSeen < 45_000;

function deliver(job) {
  if (phone.waiter) {
    const res = phone.waiter;
    phone.waiter = null;
    clearTimeout(res.jarvisTimer);
    send(res, 200, job.payload);
  } else {
    phone.queue.push(job);
  }
}

function runOnPhone(tool, args) {
  const confirm = tool === "call_contact" || tool === "send_sms";
  const waitMs = confirm ? 60_000 : 25_000;
  return new Promise((resolve) => {
    if (!phoneOnline()) {
      resolve({ text: "The phone is not connected. Ask the user to open the Jarvis app and turn on the Claude Duet link.", isError: true });
      return;
    }
    const id = crypto.randomUUID();
    const job = { id, payload: { id, tool, args } };
    const timer = setTimeout(() => {
      phone.jobs.delete(id);
      phone.queue = phone.queue.filter((j) => j.id !== id);
      resolve({
        text: confirm
          ? "No answer on the phone in time, so nothing was done."
          : "The phone did not answer in time. It may be offline or asleep.",
        isError: true,
      });
    }, waitMs);
    phone.jobs.set(id, { resolve, timer });
    deliver(job);
  });
}

async function phonePoll(req, res) {
  phone.lastSeen = Date.now();
  if (phone.waiter) send(phone.waiter, 204); // only one open poll at a time
  const job = phone.queue.shift();
  if (job) return send(res, 200, job.payload);
  phone.waiter = res;
  res.jarvisTimer = setTimeout(() => {
    if (phone.waiter === res) phone.waiter = null;
    phone.lastSeen = Date.now();
    send(res, 204);
  }, 25_000);
  req.on("close", () => {
    if (phone.waiter === res) { phone.waiter = null; clearTimeout(res.jarvisTimer); }
  });
}

async function phoneResult(req, res) {
  phone.lastSeen = Date.now();
  let body;
  try { body = JSON.parse(await readBody(req)); } catch { return send(res, 400, { error: "bad json" }); }
  const job = phone.jobs.get(body.id);
  if (!job) return send(res, 404, { error: "unknown or expired job" });
  phone.jobs.delete(body.id);
  clearTimeout(job.timer);
  job.resolve({ text: String(body.text ?? ""), isError: !!body.isError });
  send(res, 200, { ok: true });
}

// ---------- OAuth 2.1 for Claude's connector ----------

function protectedResourceMetadata(req) {
  const base = baseUrl(req);
  return {
    resource: `${base}/mcp`,
    authorization_servers: [base],
    bearer_methods_supported: ["header"],
    resource_name: "Jarvis",
  };
}

function authServerMetadata(req) {
  const base = baseUrl(req);
  return {
    issuer: base,
    authorization_endpoint: `${base}/authorize`,
    token_endpoint: `${base}/token`,
    registration_endpoint: `${base}/register`,
    response_types_supported: ["code"],
    grant_types_supported: ["authorization_code", "refresh_token"],
    code_challenge_methods_supported: ["S256"],
    token_endpoint_auth_methods_supported: ["none", "client_secret_post", "client_secret_basic"],
    scopes_supported: ["jarvis"],
  };
}

function validRedirect(uri) {
  try {
    const u = new URL(uri);
    return u.protocol === "https:" || (u.protocol === "http:" && ["localhost", "127.0.0.1"].includes(u.hostname));
  } catch { return false; }
}

async function register(req, res) {
  let body;
  try { body = JSON.parse(await readBody(req)); } catch { return send(res, 400, { error: "invalid_client_metadata" }); }
  const uris = Array.isArray(body.redirect_uris) ? body.redirect_uris.map(String) : [];
  if (!uris.length || uris.length > 5 || !uris.every(validRedirect)) {
    return send(res, 400, { error: "invalid_redirect_uri" });
  }
  // The client id carries its own redirect addresses, signed, so nothing is stored.
  const clientId = sign({ t: "client", r: uris });
  send(res, 201, {
    client_id: clientId,
    client_id_issued_at: now(),
    client_name: body.client_name,
    redirect_uris: uris,
    grant_types: ["authorization_code", "refresh_token"],
    response_types: ["code"],
    token_endpoint_auth_method: "none",
  });
}

function loginPage(params, error = "") {
  const hidden = Object.entries(params)
    .map(([k, v]) => `<input type="hidden" name="${esc(k)}" value="${esc(v)}">`).join("");
  return `<!doctype html><html lang="uz"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1"><title>Jarvis</title>
<style>body{font-family:system-ui,sans-serif;max-width:420px;margin:12vh auto;padding:0 20px;color:#222}
h1{font-size:28px}input[type=password]{width:100%;font-size:18px;padding:12px;box-sizing:border-box;margin:12px 0}
button{width:100%;font-size:18px;padding:12px;background:#1565C0;color:#fff;border:0;border-radius:8px}
.err{color:#c62828}</style></head><body>
<h1>Jarvis</h1>
<p>Claude telefoningizni boshqarishi uchun Jarvis parolini kiriting.</p>
${error ? `<p class="err">${esc(error)}</p>` : ""}
<form method="post" action="/authorize">${hidden}
<input type="password" name="password" placeholder="Parol" autofocus autocomplete="current-password">
<button type="submit">Ruxsat berish</button></form>
</body></html>`;
}

function checkAuthorizeParams(p) {
  const client = verify(p.client_id, "client");
  if (!client) return "Noma'lum ilova (client_id).";
  if (!client.r.includes(p.redirect_uri)) return "redirect_uri mos emas.";
  if (p.response_type !== "code") return "Faqat response_type=code.";
  if (!p.code_challenge || p.code_challenge_method !== "S256") return "PKCE (S256) kerak.";
  return null;
}

const AUTH_FIELDS = ["response_type", "client_id", "redirect_uri", "code_challenge", "code_challenge_method", "state", "scope", "resource"];
const pick = (src) => Object.fromEntries(AUTH_FIELDS.filter((k) => src[k] !== undefined).map((k) => [k, src[k]]));

async function authorize(req, res, url) {
  const frameHeaders = { "X-Frame-Options": "DENY", "Content-Security-Policy": "frame-ancestors 'none'" };
  if (req.method === "GET") {
    const p = pick(Object.fromEntries(url.searchParams));
    const err = checkAuthorizeParams(p);
    if (err) return send(res, 400, `<p>${esc(err)}</p>`, frameHeaders);
    return send(res, 200, loginPage(p), frameHeaders);
  }
  const form = parseForm(await readBody(req));
  const p = pick(form);
  const err = checkAuthorizeParams(p);
  if (err) return send(res, 400, `<p>${esc(err)}</p>`, frameHeaders);
  const ip = clientIp(req);
  if (loginBlocked(ip)) {
    return send(res, 429, loginPage(p, "Juda ko'p noto'g'ri urinish. 15 daqiqadan keyin qayta urinib ko'ring."), frameHeaders);
  }
  if (!sameSecret(form.password || "", PASSWORD)) {
    loginFailed(ip);
    return send(res, 401, loginPage(p, "Parol noto'g'ri."), frameHeaders);
  }
  failures.delete(ip);
  const code = sign({
    t: "code", c: crypto.randomUUID(), cid: p.client_id, ru: p.redirect_uri, cc: p.code_challenge, exp: now() + CODE_TTL,
  });
  const to = new URL(p.redirect_uri);
  to.searchParams.set("code", code);
  if (p.state) to.searchParams.set("state", p.state);
  res.writeHead(302, { Location: to.toString(), "Cache-Control": "no-store" });
  res.end();
}

const usedCodes = new Map(); // code id -> expiry, so a code works once
function issueTokens() {
  return {
    access_token: sign({ t: "access", j: crypto.randomUUID(), exp: now() + ACCESS_TTL }),
    token_type: "Bearer",
    expires_in: ACCESS_TTL,
    refresh_token: sign({ t: "refresh", j: crypto.randomUUID(), exp: now() + REFRESH_TTL }),
    scope: "jarvis",
  };
}

async function token(req, res) {
  const form = parseForm(await readBody(req));
  const basic = req.headers.authorization?.startsWith("Basic ")
    ? Buffer.from(req.headers.authorization.slice(6), "base64").toString().split(":")[0]
    : null;
  const clientId = form.client_id || (basic ? decodeURIComponent(basic) : "");
  const bad = (error, description) => send(res, 400, { error, error_description: description });

  if (form.grant_type === "authorization_code") {
    const code = verify(form.code, "code");
    if (!code) return bad("invalid_grant", "code is invalid or expired");
    if (usedCodes.has(code.c)) return bad("invalid_grant", "code already used");
    if (clientId && clientId !== code.cid) return bad("invalid_grant", "client mismatch");
    if (form.redirect_uri && form.redirect_uri !== code.ru) return bad("invalid_grant", "redirect_uri mismatch");
    const challenge = b64u(crypto.createHash("sha256").update(form.code_verifier || "").digest());
    if (challenge !== code.cc) return bad("invalid_grant", "PKCE check failed");
    usedCodes.set(code.c, code.exp);
    for (const [k, exp] of usedCodes) if (exp < now()) usedCodes.delete(k);
    return send(res, 200, issueTokens());
  }
  if (form.grant_type === "refresh_token") {
    if (!verify(form.refresh_token, "refresh")) return bad("invalid_grant", "refresh token is invalid or expired");
    return send(res, 200, issueTokens());
  }
  return bad("unsupported_grant_type", "use authorization_code or refresh_token");
}

// ---------- MCP (Streamable HTTP, JSON responses) ----------

async function handleRpc(msg) {
  const reply = (result) => ({ jsonrpc: "2.0", id: msg.id, result });
  const fail = (code, message) => ({ jsonrpc: "2.0", id: msg.id ?? null, error: { code, message } });
  if (!msg || msg.jsonrpc !== "2.0" || typeof msg.method !== "string") {
    return msg && msg.id === undefined ? null : fail(-32600, "Invalid request");
  }
  if (msg.id === undefined) return null; // a notification: nothing to answer

  switch (msg.method) {
    case "initialize": {
      const asked = msg.params?.protocolVersion;
      return reply({
        protocolVersion: SUPPORTED_VERSIONS.includes(asked) ? asked : SUPPORTED_VERSIONS[0],
        capabilities: { tools: { listChanged: false } },
        serverInfo: { name: "jarvis", title: "Jarvis", version: "0.2.0" },
        instructions: INSTRUCTIONS,
      });
    }
    case "ping":
      return reply({});
    case "tools/list":
      return reply({ tools: [...PHONE_TOOLS, STATUS_TOOL] });
    case "tools/call": {
      const name = msg.params?.name;
      const args = msg.params?.arguments ?? {};
      if (name === STATUS_TOOL.name) {
        const online = phoneOnline();
        const ago = phone.lastSeen ? Math.round((Date.now() - phone.lastSeen) / 1000) : null;
        return reply({
          content: [{ type: "text", text: online ? "The phone is connected." : `The phone is not connected${ago !== null ? ` (last seen ${ago} s ago)` : ""}.` }],
          isError: false,
        });
      }
      if (!PHONE_TOOLS.some((t) => t.name === name)) return fail(-32602, `Unknown tool: ${name}`);
      const out = await runOnPhone(name, args);
      return reply({ content: [{ type: "text", text: out.text }], isError: out.isError });
    }
    default:
      return fail(-32601, `Method not found: ${msg.method}`);
  }
}

async function mcp(req, res) {
  const base = baseUrl(req);
  if (!verify(bearer(req), "access")) {
    return send(res, 401, { error: "unauthorized" }, {
      "WWW-Authenticate": `Bearer resource_metadata="${base}/.well-known/oauth-protected-resource/mcp"`,
    });
  }
  if (req.method === "GET") return send(res, 405, undefined, { Allow: "POST" }); // no server-initiated stream
  if (req.method === "DELETE") return send(res, 200, {});
  if (req.method !== "POST") return send(res, 405, undefined, { Allow: "POST" });

  let msg;
  try { msg = JSON.parse(await readBody(req)); } catch {
    return send(res, 400, { jsonrpc: "2.0", id: null, error: { code: -32700, message: "Parse error" } });
  }
  if (Array.isArray(msg)) {
    const out = (await Promise.all(msg.map(handleRpc))).filter(Boolean);
    return out.length ? send(res, 200, out) : send(res, 202);
  }
  const out = await handleRpc(msg);
  return out ? send(res, 200, out) : send(res, 202);
}

// ---------- routing ----------

const server = http.createServer(async (req, res) => {
  const url = new URL(req.url, "http://relay");
  const path = url.pathname.replace(/\/+$/, "") || "/";
  try {
    if (path === "/health") return send(res, 200, { ok: true, phone: phoneOnline() });
    if (path === "/") return send(res, 200, "<h1>Jarvis relay</h1><p>Ishlayapti.</p>");

    if (path === "/.well-known/oauth-protected-resource" || path === "/.well-known/oauth-protected-resource/mcp") {
      return send(res, 200, protectedResourceMetadata(req), { "Access-Control-Allow-Origin": "*" });
    }
    if (path === "/.well-known/oauth-authorization-server" || path === "/.well-known/openid-configuration") {
      return send(res, 200, authServerMetadata(req), { "Access-Control-Allow-Origin": "*" });
    }
    if (path === "/register" && req.method === "POST") return await register(req, res);
    if (path === "/authorize" && (req.method === "GET" || req.method === "POST")) return await authorize(req, res, url);
    if (path === "/token" && req.method === "POST") return await token(req, res);
    if (path === "/mcp") return await mcp(req, res);

    if (path.startsWith("/phone/")) {
      if (!sameSecret(bearer(req) || "", PHONE_KEY)) return send(res, 401, { error: "bad phone key" });
      if (path === "/phone/poll" && req.method === "GET") return await phonePoll(req, res);
      if (path === "/phone/result" && req.method === "POST") return await phoneResult(req, res);
    }
    send(res, 404, { error: "not found" });
  } catch (e) {
    console.error("request failed:", e.message);
    if (!res.headersSent) send(res, 500, { error: "server error" });
  }
});

server.requestTimeout = 0; // long polls stay open
server.listen(PORT, () => console.log(`Jarvis relay listening on port ${PORT}`));
