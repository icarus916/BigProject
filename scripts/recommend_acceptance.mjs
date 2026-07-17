const baseUrl = process.env.LBN_RECOMMEND_HTTP || "http://127.0.0.1:8080";
const password = process.env.LBN_RECOMMEND_PASSWORD || "lbn123456";
const usernames = [
  process.env.LBN_RECOMMEND_USER_A || "mcclellan",
  process.env.LBN_RECOMMEND_USER_B || "ervin",
];

let checks = 0;

function assert(condition, message) {
  if (!condition) throw new Error(message);
  checks += 1;
}

async function request(path, { method = "GET", token, body } = {}) {
  const response = await fetch(`${baseUrl}${path}`, {
    method,
    headers: {
      ...(token ? { Authorization: `Bearer ${token}` } : {}),
      ...(body !== undefined ? { "Content-Type": "application/json" } : {}),
    },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  const payload = await response.json();
  if (!response.ok || payload.code !== 0) {
    throw new Error(`${method} ${path}: HTTP ${response.status}, ${payload.message || "request failed"}`);
  }
  return payload.data;
}

async function login(username) {
  const data = await request("/api/auth/login", {
    method: "POST",
    body: { username, password },
  });
  assert(Boolean(data?.token), `${username} login did not return a token`);
  return data;
}

function assertDescending(records) {
  for (let index = 1; index < records.length; index += 1) {
    assert(records[index - 1].score >= records[index].score, "Feed scores are not descending");
  }
}

const [first, second] = await Promise.all(usernames.map(login));
const [firstFeed, secondFeed] = await Promise.all([
  request("/api/recommend/feed?page=1&size=12", { token: first.token }),
  request("/api/recommend/feed?page=1&size=12", { token: second.token }),
]);
const people = await request("/api/recommend/people?n=6", { token: first.token });

assert(firstFeed.records.length > 0, "First feed is empty");
assert(secondFeed.records.length > 0, "Second feed is empty");
assertDescending(firstFeed.records);
assertDescending(secondFeed.records);
assert(firstFeed.records.every((item) => item.post && item.reason), "Feed items need posts and explanations");
assert(Math.abs(firstFeed.weights.alpha + firstFeed.weights.beta + firstFeed.weights.gamma - 1) < 1e-6,
  "Static recommendation weights must sum to one");

const firstOrder = firstFeed.records.map((item) => item.post.id).join(",");
const secondOrder = secondFeed.records.map((item) => item.post.id).join(",");
assert(firstOrder !== secondOrder, "Two different users received an identical ordered feed");
assert(people.length > 0, "People You May Like is empty");
assert(people.every((item) => item.user && item.reason && Number.isFinite(item.score)),
  "People suggestions need a user, score, and explanation");
assert(people.every((item) => Number(item.user.id) !== Number(first.user.id)),
  "People suggestions must exclude the current user");
assert(people.some((item) => /liked|saved|authors you like/i.test(item.reason)),
  "People suggestions are not using like/favorite behavior");

const postId = firstFeed.records[0].post.id;
const beforeStatus = await request(`/api/post/interactions?ids=${postId}`, { token: first.token });
const beforeLiked = Boolean(beforeStatus[postId]?.liked);
const beforeDetail = await request(`/api/post/${postId}`, { token: first.token });
let changed = false;

try {
  const afterLiked = await request(`/api/post/${postId}/like`, { method: "POST", token: first.token });
  changed = true;
  assert(afterLiked !== beforeLiked, "Like toggle did not change state");

  const afterStatus = await request(`/api/post/interactions?ids=${postId}`, { token: first.token });
  assert(Boolean(afterStatus[postId]?.liked) === afterLiked, "Batch interaction state is inconsistent");

  const activity = await request("/api/post/activity/likes?page=1&size=50", { token: first.token });
  const present = activity.records.some((item) => Number(item.postId) === Number(postId));
  assert(present === afterLiked, "Profile like activity does not match the toggled state");

  const afterDetail = await request(`/api/post/${postId}`, { token: first.token });
  const expectedCount = beforeDetail.post.likeCount + (afterLiked ? 1 : -1);
  assert(afterDetail.post.likeCount === Math.max(0, expectedCount), "Post like count is inconsistent");
} finally {
  if (changed) {
    const restored = await request(`/api/post/${postId}/like`, { method: "POST", token: first.token });
    assert(restored === beforeLiked, "Acceptance test could not restore the original like state");
  }
}

console.log(`PASS checks=${checks} users=${usernames.join(",")} post=${postId}`);
