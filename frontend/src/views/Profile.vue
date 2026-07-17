<template>
  <div v-if="user" class="profile">
    <div class="card hero">
      <div class="cover"></div>
      <div class="headline">
        <img :src="user.avatar || fallback" class="pfp" :alt="`${user.displayName || user.username} avatar`" @error="onImageError" />
        <div class="idblock">
          <h2 class="serif">{{ user.displayName }}</h2>
          <div class="sub muted">{{ user.position || 'No position provided' }}</div>
          <div class="chips">
            <span class="tag" v-if="user.party">{{ user.party }}</span>
            <span class="tag" v-if="user.state">{{ user.state }}</span>
          </div>
        </div>
        <div class="ops">
          <template v-if="!isMe">
            <button class="btn" :class="{ ghost: following }" @click="toggleFollow">
              {{ following ? 'Following' : 'Follow' }}
            </button>
            <button v-if="friendStatus.status === 'NONE'" class="btn ghost" :disabled="friendBusy" @click="sendFriendRequest">Add Friend</button>
            <button v-else-if="friendStatus.status === 'PENDING' && friendStatus.direction === 'INCOMING'" class="btn" :disabled="friendBusy" @click="acceptFriend">Accept Friend</button>
            <button v-else-if="friendStatus.status === 'PENDING'" class="btn ghost" :disabled="friendBusy" @click="cancelFriend">Request Sent</button>
            <button v-else-if="friendStatus.status === 'ACCEPTED'" class="btn" :disabled="friendBusy" @click="openChat">Message</button>
            <button v-else-if="friendStatus.status === 'BLOCKED'" class="btn ghost" :disabled="friendBusy" @click="unblock">Unblock</button>
            <button v-else-if="friendStatus.status === 'BLOCKED_BY_PEER'" class="btn ghost" disabled>Unavailable</button>
            <button v-if="friendStatus.status !== 'BLOCKED' && friendStatus.status !== 'BLOCKED_BY_PEER'" class="text-danger" :disabled="friendBusy" @click="block">Block</button>
          </template>
          <button v-else class="btn ghost" @click="editing = !editing">
            {{ editing ? 'Done' : 'Edit Profile' }}
          </button>
        </div>
      </div>

      <div v-if="friendError" class="friend-error">{{ friendError }}</div>
      <div class="about">
        <template v-if="editing">
          <label class="muted">Bio</label>
          <textarea class="input" v-model="bioDraft" rows="4"></textarea>
          <div class="interest-edit-label">
            <label class="muted">Interests (optional)</label>
            <span>{{ interestDraft.length }}/{{ MAX_INTERESTS }}</span>
          </div>
          <div class="interest-picker">
            <button
              v-for="topic in TOPICS"
              :key="topic"
              type="button"
              class="interest-option"
              :class="{ on: interestDraft.includes(topic) }"
              :disabled="!interestDraft.includes(topic) && interestDraft.length >= MAX_INTERESTS"
              @click="toggleInterest(topic)"
            >
              {{ topic }}
            </button>
          </div>
          <p class="muted interest-help">Choose up to five topics to improve your recommendations.</p>
          <button class="btn sm" @click="save">Save</button>
        </template>
        <template v-else>
          <p class="bio">{{ user.bio || 'This user has not written a bio yet.' }}</p>
          <div class="interests">
            <span class="tag" v-for="interest in user.interests" :key="interest">{{ interest }}</span>
            <span v-if="!user.interests?.length" class="muted interest-empty">No interests selected.</span>
          </div>
          <div class="edu muted" v-if="user.almaMater">Education: {{ user.almaMater }}</div>
        </template>
      </div>
    </div>

    <section v-if="isMe" class="activity-library">
      <div class="library-intro">
        <div>
          <div class="eyebrow">Your activity</div>
          <h3 class="serif">Likes &amp; saved posts</h3>
        </div>
        <p class="muted">Only you can see these collections.</p>
      </div>

      <div class="shelf card" v-for="shelf in shelves" :key="shelf.type">
        <header class="shelf-head">
          <div class="shelf-title">
            <span class="shelf-icon">{{ shelf.icon }}</span>
            <div>
              <h4>{{ shelf.title }}</h4>
              <span class="muted">{{ shelf.count }} posts</span>
            </div>
          </div>
          <button class="view-more" @click="$router.push(`/me/${shelf.type}`)">
            View more <span aria-hidden="true">→</span>
          </button>
        </header>

        <div v-if="activityLoading && !shelf.posts.length" class="shelf-state muted">Loading…</div>
        <div v-else-if="shelf.posts.length" class="preview-row">
          <PostCard
            v-for="post in shelf.posts"
            :key="`${shelf.type}-${post.id}`"
            :post="post"
            :liked="post.viewerLiked"
            :favorited="post.viewerFavorited"
            compact
            @interaction="onInteraction"
          />
        </div>
        <div v-else class="shelf-state muted">{{ shelf.empty }}</div>
      </div>
    </section>

    <h3 class="serif sechead">Posts: {{ posts.length }}</h3>
    <div class="masonry" v-if="posts.length">
      <PostCard
        v-for="post in posts"
        :key="post.id"
        :post="post"
        :liked="post.viewerLiked"
        :favorited="post.viewerFavorited"
        @interaction="onInteraction"
      />
    </div>
    <div v-else class="muted empty card">No posts yet.</div>
  </div>
</template>

<script setup>
import { ref, computed, onMounted, watch } from "vue";
import { useRoute, useRouter } from "vue-router";
import api from "../api";
import PostCard from "../components/PostCard.vue";
import {
  applyInteraction,
  attachInteractionStatus,
  hydratePostAuthors,
  postsFromActivity,
} from "../api/postActivity";
import { useAuth } from "../store/auth";
import { useFriendStore } from "../store/friend";
import { useChatStore } from "../store/chat";
import { MAX_INTERESTS, TOPICS } from "../constants/topics";

const route = useRoute();
const router = useRouter();
const auth = useAuth();
const friends = useFriendStore();
const chat = useChatStore();
const user = ref(null);
const posts = ref([]);
const following = ref(false);
const editing = ref(false);
const bioDraft = ref("");
const interestDraft = ref([]);
const friendStatus = ref({ status: "NONE", canMessage: false });
const friendBusy = ref(false);
const friendError = ref("");
const likedPreview = ref([]);
const favoritePreview = ref([]);
const likedTotal = ref(0);
const favoriteTotal = ref(0);
const activityLoading = ref(false);
const fallback = "data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' width='96' height='96'%3E%3Crect width='96' height='96' fill='%232a6fb5'/%3E%3C/svg%3E";

const targetId = computed(() => Number(route.params.id) || Number(auth.user?.id));
const isMe = computed(() => targetId.value === Number(auth.user?.id));
const shelves = computed(() => [
  {
    type: "likes",
    title: "Liked posts",
    icon: "♥",
    count: likedTotal.value,
    posts: likedPreview.value,
    empty: "Tap the heart on a post and it will appear here.",
  },
  {
    type: "favorites",
    title: "Saved posts",
    icon: "★",
    count: favoriteTotal.value,
    posts: favoritePreview.value,
    empty: "Save a post to keep it close for later.",
  },
]);

function onImageError(event) { event.target.src = fallback; }
function errorMessage(exception) { return exception.response?.data?.message || exception.message || "Operation failed"; }

async function load() {
  const id = targetId.value;
  friendError.value = "";
  const profileResponse = await api.get(`/api/user/${id}`);
  if (profileResponse.code === 0) {
    user.value = profileResponse.data;
    bioDraft.value = profileResponse.data.bio || "";
    interestDraft.value = [...(profileResponse.data.interests || [])];
  }
  const postResponse = await api.get("/api/post/page", { params: { authorId: id, size: 30 } });
  if (postResponse.code === 0) {
    const authored = (postResponse.data.records || []).map((post) => ({
      ...post,
      authorName: user.value?.displayName,
      authorAvatar: user.value?.avatar,
      authorPosition: user.value?.position,
    }));
    posts.value = await attachInteractionStatus(authored);
  }
  if (isMe.value) {
    await loadActivity();
  } else {
    likedPreview.value = [];
    favoritePreview.value = [];
    likedTotal.value = 0;
    favoriteTotal.value = 0;
  }
  if (!isMe.value) {
    const [followResponse, status] = await Promise.all([
      api.get(`/api/user/${id}/isFollowing`),
      friends.status(id),
    ]);
    if (followResponse.code === 0) following.value = followResponse.data;
    friendStatus.value = status;
  }
}

async function activityPreview(response, type) {
  if (response.code !== 0) throw new Error(response.message || "Unable to load activity");
  let prepared = postsFromActivity(response.data, type);
  prepared = await hydratePostAuthors(prepared);
  return attachInteractionStatus(prepared);
}

async function loadActivity() {
  activityLoading.value = true;
  try {
    const [likedResponse, favoriteResponse] = await Promise.all([
      api.get("/api/post/activity/likes", { params: { page: 1, size: 4 } }),
      api.get("/api/post/activity/favorites", { params: { page: 1, size: 4 } }),
    ]);
    const [likes, favorites] = await Promise.all([
      activityPreview(likedResponse, "likes"),
      activityPreview(favoriteResponse, "favorites"),
    ]);
    likedPreview.value = likes;
    favoritePreview.value = favorites;
    likedTotal.value = Number(likedResponse.data?.total) || 0;
    favoriteTotal.value = Number(favoriteResponse.data?.total) || 0;
  } catch (exception) {
    friendError.value = errorMessage(exception);
  } finally {
    activityLoading.value = false;
  }
}

function onInteraction(event) {
  posts.value = applyInteraction(posts.value, event);
  likedPreview.value = applyInteraction(likedPreview.value, event);
  favoritePreview.value = applyInteraction(favoritePreview.value, event);
  if (isMe.value) loadActivity();
}

async function runFriend(operation) {
  friendBusy.value = true;
  friendError.value = "";
  try {
    await operation();
    if (!isMe.value) friendStatus.value = await friends.status(targetId.value);
  } catch (exception) {
    friendError.value = errorMessage(exception);
  } finally {
    friendBusy.value = false;
  }
}

async function toggleFollow() {
  if (following.value) {
    await api.delete(`/api/user/follow/${targetId.value}`);
    following.value = false;
  } else {
    await api.post(`/api/user/follow/${targetId.value}`);
    following.value = true;
  }
}
async function sendFriendRequest() {
  const note = window.prompt("Add a short note to your friend request (optional):", "");
  if (note === null) return;
  await runFriend(() => friends.request(targetId.value, note));
}
async function acceptFriend() {
  await runFriend(() => friends.accept(friendStatus.value.id));
}
async function cancelFriend() {
  if (!window.confirm("Cancel this friend request?")) return;
  await runFriend(() => friends.cancel(friendStatus.value.id));
}
async function openChat() {
  await runFriend(async () => {
    const conversation = await chat.openFriend(targetId.value);
    await router.push(`/messages/${conversation.id}`);
  });
}
async function block() {
  if (!window.confirm("Block this user? Any friendship and active conversation will be closed.")) return;
  await runFriend(() => friends.block(targetId.value, "Blocked from profile"));
}
async function unblock() {
  await runFriend(() => friends.unblock(targetId.value));
}
function toggleInterest(topic) {
  if (interestDraft.value.includes(topic)) {
    interestDraft.value = interestDraft.value.filter((item) => item !== topic);
  } else if (interestDraft.value.length < MAX_INTERESTS) {
    interestDraft.value = interestDraft.value.concat(topic);
  }
}
async function save() {
  const response = await api.put("/api/user/me", {
    bio: bioDraft.value,
    interests: interestDraft.value,
  });
  if (response.code === 0) {
    editing.value = false;
    await load();
    if (isMe.value && user.value) {
      auth.user = { ...auth.user, bio: user.value.bio, interests: user.value.interests };
      auth.persist();
    }
  }
}

onMounted(() => load().catch((exception) => { friendError.value = errorMessage(exception); }));
watch(() => route.params.id, () => load().catch((exception) => { friendError.value = errorMessage(exception); }));
</script>

<style scoped>
.profile { max-width: 1040px; margin: 0 auto; min-width: 0; }
.hero { overflow: hidden; margin-bottom: 26px; isolation: isolate; }
.cover {
  position: relative;
  height: 140px;
  background: linear-gradient(120deg, #1e5fa8, #6ba3d6 60%, #bcd8ef);
}
.cover::after {
  content: "";
  position: absolute;
  inset: 0;
  background: radial-gradient(circle at 82% 20%, rgba(255, 255, 255, 0.26), transparent 34%);
  pointer-events: none;
}
.headline {
  position: relative;
  z-index: 1;
  display: grid;
  grid-template-columns: 104px minmax(180px, 1fr) auto;
  align-items: start;
  gap: 18px;
  padding: 0 28px 22px;
  margin-top: -48px;
}
.pfp { width: 96px; height: 96px; border-radius: 24px; object-fit: cover; border: 4px solid #fff; box-shadow: var(--shadow); background: #fff; }
.idblock { min-width: 0; padding-top: 56px; }
.idblock h2 { margin: 0; color: var(--blue-900); font-size: 26px; line-height: 1.2; overflow-wrap: anywhere; }
.sub { max-width: 62ch; font-size: 13px; line-height: 1.45; margin-top: 4px; overflow-wrap: anywhere; }
.chips { display: flex; gap: 8px; margin-top: 8px; flex-wrap: wrap; }
.chips .tag, .interests .tag { max-width: 100%; overflow-wrap: anywhere; }
.ops { min-width: 0; padding-top: 56px; display: flex; align-items: center; justify-content: flex-end; gap: 8px; flex-wrap: wrap; max-width: 500px; }
.ops .btn { white-space: nowrap; }
.text-danger { border: none; background: transparent; color: #af3c49; font-size: 12px; padding: 5px; }
.friend-error { margin: 16px 28px 0 142px; color: #a63643; background: #fff0f2; border-radius: 10px; padding: 8px 12px; font-size: 12px; }
.about { padding: 20px 28px 26px; border-top: 1px solid var(--line); display: flex; flex-direction: column; gap: 10px; }
.about label { font-size: 12px; margin-top: 6px; }
.bio { font-family: var(--serif); font-size: 15px; line-height: 1.8; margin: 0; color: var(--ink); overflow-wrap: anywhere; }
.interests { display: flex; gap: 8px; flex-wrap: wrap; }
.interest-edit-label { display: flex; align-items: center; justify-content: space-between; margin-top: 6px; }
.interest-edit-label label { margin: 0; }
.interest-edit-label span { color: var(--blue-600); font-size: 11px; font-weight: 700; }
.interest-picker { display: flex; flex-wrap: wrap; gap: 7px; }
.interest-option {
  border: 1px solid var(--line);
  border-radius: 999px;
  background: #fff;
  color: var(--muted);
  padding: 7px 11px;
  font-size: 11px;
}
.interest-option.on { border-color: var(--blue-300); background: var(--blue-50); color: var(--blue-700); font-weight: 700; }
.interest-option:disabled { cursor: not-allowed; opacity: 0.45; }
.interest-help, .interest-empty { font-size: 11px; }
.interest-help { margin: -2px 0 0; }
.edu { font-size: 13px; line-height: 1.55; overflow-wrap: anywhere; }
.activity-library { margin: 4px 0 30px; display: flex; flex-direction: column; gap: 16px; }
.library-intro { display: flex; align-items: end; justify-content: space-between; gap: 18px; }
.library-intro h3 { margin: 2px 0 0; color: var(--blue-900); font-size: 23px; }
.library-intro p { margin: 0 0 3px; font-size: 12px; }
.eyebrow { color: var(--blue-600); font-size: 11px; font-weight: 800; letter-spacing: 0.16em; text-transform: uppercase; }
.shelf { padding: 18px; overflow: hidden; }
.shelf-head { display: flex; align-items: center; justify-content: space-between; gap: 16px; margin-bottom: 15px; }
.shelf-title { display: flex; align-items: center; gap: 11px; }
.shelf-title h4 { margin: 0 0 2px; color: var(--ink); font-size: 15px; }
.shelf-title .muted { font-size: 11px; }
.shelf-icon {
  width: 38px;
  height: 38px;
  border-radius: 12px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  color: #fff;
  background: linear-gradient(135deg, var(--blue-700), var(--blue-400));
  box-shadow: 0 7px 18px rgba(30, 95, 168, 0.2);
}
.shelf:nth-of-type(3) .shelf-icon { background: linear-gradient(135deg, #b6842d, #dfb65e); }
.view-more { border: 0; background: transparent; color: var(--blue-700); font-size: 12px; font-weight: 700; padding: 7px 2px; }
.view-more:hover { color: var(--blue-900); }
.preview-row { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 14px; align-items: start; }
.shelf-state { min-height: 82px; display: flex; align-items: center; justify-content: center; text-align: center; font-size: 12px; border: 1px dashed var(--line); border-radius: 13px; background: var(--blue-50); }
.sechead { color: var(--blue-900); margin: 0 0 16px; }
.masonry { columns: 3 220px; column-gap: 18px; }
.masonry > * { break-inside: avoid; margin-bottom: 18px; display: inline-block; width: 100%; }
.empty { padding: 34px; text-align: center; }
@media (max-width: 820px) {
  .masonry { columns: 2 150px; }
  .preview-row { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .headline { grid-template-columns: 104px minmax(0, 1fr); }
  .ops { grid-column: 1 / -1; max-width: none; padding-top: 0; justify-content: flex-start; }
  .friend-error { margin: 0 28px 16px; }
}
@media (max-width: 560px) {
  .cover { height: 112px; }
  .headline { grid-template-columns: 84px minmax(0, 1fr); gap: 12px; margin-top: -40px; padding: 0 16px 18px; }
  .pfp { width: 80px; height: 80px; border-radius: 20px; }
  .idblock { padding-top: 46px; }
  .idblock h2 { font-size: 22px; }
  .ops { gap: 7px; }
  .ops .btn { flex: 1 1 auto; }
  .friend-error { margin: 0 16px 14px; }
  .about { padding: 18px 16px 22px; }
  .library-intro { align-items: flex-start; flex-direction: column; gap: 4px; }
  .preview-row { display: flex; overflow-x: auto; padding-bottom: 6px; scroll-snap-type: x mandatory; }
  .preview-row > * { min-width: 230px; scroll-snap-align: start; }
  .shelf { padding: 14px; }
}
</style>
