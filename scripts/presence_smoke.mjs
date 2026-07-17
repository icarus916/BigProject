import { Client } from "../frontend/node_modules/@stomp/stompjs/esm6/index.js";

const baseUrl = process.env.LBN_SMOKE_HTTP || "http://127.0.0.1:8080";
const wsUrl = process.env.LBN_SMOKE_WS || "ws://127.0.0.1:8080/ws/chat";

async function request(path, { method = "GET", token, body } = {}) {
  const response = await fetch(`${baseUrl}${path}`, {
    method,
    headers: {
      ...(token ? { Authorization: `Bearer ${token}` } : {}),
      ...(body ? { "Content-Type": "application/json" } : {}),
    },
    body: body ? JSON.stringify(body) : undefined,
  });
  const payload = await response.json();
  if (!response.ok || payload.code !== 0) throw new Error(payload.message || `${method} ${path} failed`);
  return payload.data;
}

const user = await request("/api/auth/login", {
  method: "POST",
  body: { username: "mcclellan", password: "lbn123456" },
});
const admin = await request("/api/auth/admin/login", {
  method: "POST",
  body: { username: "admin", password: "admin123" },
});
const before = Number((await request("/api/admin/stats", { token: admin.token })).onlineUsers);

let client;
await new Promise((resolve, reject) => {
  const timeout = setTimeout(() => reject(new Error("STOMP connection timed out")), 10_000);
  client = new Client({
    webSocketFactory: () => new WebSocket(wsUrl),
    connectHeaders: { Authorization: `Bearer ${user.token}` },
    reconnectDelay: 0,
    onConnect: () => { clearTimeout(timeout); resolve(); },
    onStompError: (frame) => { clearTimeout(timeout); reject(new Error(frame.headers?.message || "STOMP error")); },
  });
  client.activate();
});

await new Promise((resolve) => setTimeout(resolve, 300));
const connected = Number((await request("/api/admin/stats", { token: admin.token })).onlineUsers);
if (connected !== before + 1) throw new Error(`Expected ${before + 1} online after connect, got ${connected}`);

await client.deactivate();
await new Promise((resolve) => setTimeout(resolve, 500));
const disconnected = Number((await request("/api/admin/stats", { token: admin.token })).onlineUsers);
if (disconnected !== before) throw new Error(`Expected ${before} online after disconnect, got ${disconnected}`);

console.log(`PASS before=${before} connected=${connected} disconnected=${disconnected}`);
