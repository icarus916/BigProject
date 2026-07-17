const baseUrl = process.env.LBN_ACCEPTANCE_HTTP || "http://127.0.0.1:8080";
const password = process.env.LBN_ACCEPTANCE_PASSWORD || "lbn123456";
const accounts = {
  sender: { username: process.env.LBN_OFFLINE_USER_A || "evanbayh1", password },
  recipient: { username: process.env.LBN_OFFLINE_USER_B || "georgevoinovich", password },
};

let checks = 0;

function assert(condition, message) {
  if (!condition) throw new Error(message);
  checks += 1;
}

async function rawRequest(path, { method = "GET", token, body } = {}) {
  const response = await fetch(`${baseUrl}${path}`, {
    method,
    headers: {
      ...(token ? { Authorization: `Bearer ${token}` } : {}),
      ...(body !== undefined ? { "Content-Type": "application/json" } : {}),
    },
    body: body !== undefined ? JSON.stringify(body) : undefined,
  });
  let payload;
  try {
    payload = await response.json();
  } catch {
    payload = { code: response.status, message: await response.text() };
  }
  return { response, payload };
}

async function request(path, options = {}) {
  const { response, payload } = await rawRequest(path, options);
  if (!response.ok || payload.code !== 0) {
    throw new Error(`${options.method || "GET"} ${path}: HTTP ${response.status}, ${payload.message || "request failed"}`);
  }
  return payload.data;
}

async function login(account) {
  const data = await request("/api/auth/login", { method: "POST", body: account });
  assert(Boolean(data?.token && data?.user?.id), `Login failed for ${account.username}`);
  return data;
}

async function assertOffline(...users) {
  const ids = users.map((user) => user.user.id);
  const presence = await request(`/api/chat/presence?ids=${ids.join(",")}`, { token: users[0].token });
  for (const user of users) {
    assert(presence?.[user.user.id] !== true,
      `${user.user.username} is currently connected by WebSocket; use an offline test account via LBN_OFFLINE_USER_A/B`);
  }
}

async function normalizeNoFriendship(a, b) {
  for (let attempt = 0; attempt < 5; attempt += 1) {
    const status = await request(`/api/friends/${b.user.id}/status`, { token: a.token });
    if (["NONE", "DELETED", "REJECTED", "CANCELLED"].includes(status.status)) return;
    if (status.status === "BLOCKED") {
      await request(`/api/friends/${b.user.id}/block`, { method: "DELETE", token: a.token });
    } else if (status.status === "BLOCKED_BY_PEER") {
      await request(`/api/friends/${a.user.id}/block`, { method: "DELETE", token: b.token });
    } else if (status.status === "ACCEPTED") {
      await request(`/api/friends/${b.user.id}`, { method: "DELETE", token: a.token });
    } else if (status.status === "PENDING") {
      const requesterIsA = Number(status.requesterId) === Number(a.user.id);
      await request(`/api/friends/requests/${status.id}/${requesterIsA ? "cancel" : "reject"}`, {
        method: "POST",
        token: a.token,
      });
    } else {
      throw new Error(`Unsupported friendship status: ${status.status}`);
    }
  }
  throw new Error("Could not normalize the offline acceptance-test friendship state");
}

const a = await login(accounts.sender);
const b = await login(accounts.recipient);
assert(Number(a.user.id) !== Number(b.user.id), "Offline acceptance requires two different users");

let cleanupRequired = false;

try {
  // This script intentionally never creates a WebSocket/STOMP client. Login and
  // all following operations use HTTP only, so neither account becomes online.
  await assertOffline(a, b);
  await normalizeNoFriendship(a, b);

  const requested = await request("/api/friends/requests", {
    method: "POST",
    token: a.token,
    body: { targetUserId: b.user.id, message: "Offline delivery acceptance test" },
  });
  cleanupRequired = true;
  assert(requested.status === "PENDING", "Friend request was not persisted as PENDING");
  await assertOffline(a, b);

  const outgoing = await request("/api/friends/requests/outgoing", { token: a.token });
  assert(outgoing.some((row) => Number(row.id) === Number(requested.id)),
    "Sender cannot reload the persisted outgoing request while offline");
  const incoming = await request("/api/friends/requests/incoming", { token: b.token });
  const relation = incoming.find((row) => Number(row.id) === Number(requested.id));
  assert(Boolean(relation), "Offline recipient cannot reload the persisted incoming request");

  await request(`/api/friends/requests/${relation.id}/accept`, { method: "POST", token: b.token });
  const accepted = await request(`/api/friends/${b.user.id}/status`, { token: a.token });
  assert(accepted.status === "ACCEPTED", "Offline recipient could not accept the friend request over HTTP");

  const conversation = await request(`/api/chat/conversations/private/${b.user.id}`, {
    method: "POST",
    token: a.token,
  });
  assert(Boolean(conversation?.id), "Accepted offline friendship did not create a conversation");
  await assertOffline(a, b);

  const clientMessageId = `offline-${Date.now()}-${Math.random().toString(36).slice(2, 10)}`;
  const content = `offline-message-${new Date().toISOString()}`;
  const sent = await request(`/api/chat/conversations/${conversation.id}/messages`, {
    method: "POST",
    token: a.token,
    body: { clientMessageId, content, replyToId: null },
  });
  assert(Boolean(sent?.id), "Message was not persisted while both users were offline");
  await assertOffline(a, b);

  const recipientConversations = await request("/api/chat/conversations", { token: b.token });
  const recipientConversation = recipientConversations.find((row) => Number(row.id) === Number(conversation.id));
  assert(Number(recipientConversation?.unreadCount) >= 1,
    "Offline recipient's durable unread count did not increase");

  const history = await request(`/api/chat/conversations/${conversation.id}/messages?limit=100`, { token: b.token });
  assert(history.some((message) => Number(message.id) === Number(sent.id) && message.content === content),
    "Offline recipient cannot reload the persisted message history");

  await request(`/api/chat/conversations/${conversation.id}/read`, {
    method: "PUT",
    token: b.token,
    body: { lastMessageId: sent.id },
  });
  const afterRead = await request("/api/chat/conversations", { token: b.token });
  assert(Number(afterRead.find((row) => Number(row.id) === Number(conversation.id))?.unreadCount) === 0,
    "Offline recipient could not clear the durable unread count");

  console.log(`PASS checks=${checks} relation=${relation.id} conversation=${conversation.id} message=${sent.id} websockets=0`);
} finally {
  if (cleanupRequired) await normalizeNoFriendship(a, b).catch(() => {});
}
