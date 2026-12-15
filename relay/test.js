// End-to-end check: OAuth sign-in, MCP calls and a fake phone. Run: npm test
import { spawn } from "node:child_process";
import crypto from "node:crypto";
import assert from "node:assert/strict";

const PORT = 18787;
const BASE = `http://127.0.0.1:${PORT}`;
const env = { ...process.env, PORT: String(PORT), PUBLIC_URL: BASE,
  JARVIS_PASSWORD: "test-password-123", JARVIS_PHONE_KEY: "test-phone-key-0123456789abcdef" };
const srv = spawn(process.execPath, ["server.js"], { env, stdio: ["ignore", "pipe", "inherit"] });
await new Promise((r) => srv.stdout.once("data", r));

const ok = (name) => console.log("ok -", name);
try {
  // Unauthenticated MCP is refused and points at the metadata.
  let r = await fetch(`${BASE}/mcp`, { method: "POST", body: "{}" });
  assert.equal(r.status, 401);
  assert.match(r.headers.get("www-authenticate"), /resource_metadata=/);
  ok("mcp needs a token");

  const prm = await (await fetch(`${BASE}/.well-known/oauth-protected-resource/mcp`)).json();
  const asm = await (await fetch(`${prm.authorization_servers[0]}/.well-known/oauth-authorization-server`)).json();
  assert.equal(asm.token_endpoint, `${BASE}/token`);
  ok("metadata");

  // Dynamic client registration.
  const redirect = "https://claude.ai/api/mcp/auth_callback";
  const reg = await (await fetch(asm.registration_endpoint, { method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ client_name: "test", redirect_uris: [redirect] }) })).json();
  assert.ok(reg.client_id);
  ok("register");

  const verifier = crypto.randomBytes(32).toString("base64url");
  const challenge = crypto.createHash("sha256").update(verifier).digest("base64url");
  const params = { response_type: "code", client_id: reg.client_id, redirect_uri: redirect,
    code_challenge: challenge, code_challenge_method: "S256", state: "xyz" };
  r = await fetch(`${asm.authorization_endpoint}?${new URLSearchParams(params)}`);
  assert.equal(r.status, 200);
  assert.match(await r.text(), /type="password"/);
  ok("login page");

  r = await fetch(asm.authorization_endpoint, { method: "POST", redirect: "manual",
    body: new URLSearchParams({ ...params, password: "wrong" }) });
  assert.equal(r.status, 401);
  ok("wrong password refused");

  r = await fetch(asm.authorization_endpoint, { method: "POST", redirect: "manual",
    body: new URLSearchParams({ ...params, password: env.JARVIS_PASSWORD }) });
  assert.equal(r.status, 302);
  const loc = new URL(r.headers.get("location"));
  assert.equal(loc.searchParams.get("state"), "xyz");
  const code = loc.searchParams.get("code");
  ok("right password gives a code");

  const tokenReq = (extra) => fetch(asm.token_endpoint, { method: "POST",
    body: new URLSearchParams({ grant_type: "authorization_code", code, redirect_uri: redirect,
      client_id: reg.client_id, ...extra }) });
  r = await tokenReq({ code_verifier: "wrong-verifier" });
  assert.equal(r.status, 400);
  let tok = await (await tokenReq({ code_verifier: verifier })).json();
  assert.ok(tok.access_token && tok.refresh_token);
  r = await tokenReq({ code_verifier: verifier });
  assert.equal(r.status, 400, "a code works once");
  tok = await (await fetch(asm.token_endpoint, { method: "POST",
    body: new URLSearchParams({ grant_type: "refresh_token", refresh_token: tok.refresh_token }) })).json();
  assert.ok(tok.access_token);
  ok("token, PKCE, single-use code, refresh");

  let id = 0;
  const rpc = async (method, params) => {
    const res = await fetch(`${BASE}/mcp`, { method: "POST",
      headers: { Authorization: `Bearer ${tok.access_token}`, "Content-Type": "application/json",
        Accept: "application/json, text/event-stream" },
      body: JSON.stringify({ jsonrpc: "2.0", id: ++id, method, params }) });
    return res.json();
  };
  const init = await rpc("initialize", { protocolVersion: "2025-06-18", capabilities: {}, clientInfo: { name: "t", version: "1" } });
  assert.equal(init.result.protocolVersion, "2025-06-18");
  const list = await rpc("tools/list", {});
  assert.ok(list.result.tools.some((t) => t.name === "call_contact"));
  ok(`initialize and tools/list (${list.result.tools.length} tools)`);

  let out = await rpc("tools/call", { name: "get_battery", arguments: {} });
  assert.equal(out.result.isError, true);
  assert.match(out.result.content[0].text, /not connected/);
  ok("offline phone reported");

  // Fake phone: wrong key refused, then poll and answer.
  r = await fetch(`${BASE}/phone/poll`, { headers: { Authorization: "Bearer nope" } });
  assert.equal(r.status, 401);
  const phoneAuth = { Authorization: `Bearer ${env.JARVIS_PHONE_KEY}` };
  const pollOnce = async () => {
    const res = await fetch(`${BASE}/phone/poll`, { headers: phoneAuth });
    if (res.status !== 200) return false;
    const job = await res.json();
    await fetch(`${BASE}/phone/result`, { method: "POST", headers: { ...phoneAuth, "Content-Type": "application/json" },
      body: JSON.stringify({ id: job.id, text: `ran ${job.tool} ${JSON.stringify(job.args)}`, isError: false }) });
    return true;
  };
  const phoneDone = pollOnce();
  await new Promise((r) => setTimeout(r, 200));
  out = await rpc("tools/call", { name: "set_volume", arguments: { percent: 40 } });
  assert.equal(await phoneDone, true);
  assert.equal(out.result.isError, false);
  assert.match(out.result.content[0].text, /ran set_volume \{"percent":40\}/);
  const status = await rpc("tools/call", { name: "phone_status", arguments: {} });
  assert.match(status.result.content[0].text, /is connected/);
  ok("tool call goes to the phone and back");

  r = await fetch(`${BASE}/mcp`, { method: "POST", headers: { Authorization: "Bearer forged.token" }, body: "{}" });
  assert.equal(r.status, 401);
  ok("forged token refused");
  console.log("all good");
} finally {
  srv.kill();
}
