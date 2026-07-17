<template>
  <section class="saved-view">
    <header class="saved-head">
      <div>
        <button class="back" @click="$router.push('/me')">← Back to profile</button>
        <h2 class="serif">{{ title }}</h2>
        <p class="muted">{{ total }} posts in your private activity library</p>
      </div>
      <nav class="tabs" aria-label="Activity type">
        <router-link to="/me/likes" :class="{ on: type === 'likes' }">Liked</router-link>
        <router-link to="/me/favorites" :class="{ on: type === 'favorites' }">Saved</router-link>
      </nav>
    </header>

    <div v-if="error" class="card state error">{{ error }}</div>
    <div v-else-if="loading && !posts.length" class="card state muted">Loading your posts…</div>
    <div v-else-if="!posts.length" class="card state muted">
      {{ type === 'likes' ? 'Posts you like will appear here.' : 'Posts you save will appear here.' }}
    </div>

    <div v-else class="grid">
      <PostCard
        v-for="post in posts"
        :key="post.id"
        :post="post"
        :liked="post.viewerLiked"
        :favorited="post.viewerFavorited"
        @interaction="onInteraction"
      />
    </div>

    <div v-if="posts.length < total" class="more">
      <button class="btn ghost" :disabled="loading" @click="loadMore">
        {{ loading ? 'Loading…' : 'Load more' }}
      </button>
    </div>
  </section>
</template>

<script setup>
import { computed, ref, watch } from "vue";
import { useRoute } from "vue-router";
import api from "../api";
import PostCard from "../components/PostCard.vue";
import {
  applyInteraction,
  attachInteractionStatus,
  hydratePostAuthors,
  postsFromActivity,
} from "../api/postActivity";

const route = useRoute();
const posts = ref([]);
const total = ref(0);
const page = ref(1);
const loading = ref(false);
const error = ref("");

const type = computed(() => (route.params.type === "favorites" ? "favorites" : "likes"));
const title = computed(() => (type.value === "likes" ? "Posts you liked" : "Your saved posts"));

function message(errorValue) {
  return errorValue?.response?.data?.message || errorValue?.message || "Unable to load this activity.";
}

async function fetchPage(reset = false) {
  if (loading.value) return;
  if (reset) {
    page.value = 1;
    posts.value = [];
    total.value = 0;
  }
  loading.value = true;
  error.value = "";
  try {
    const response = await api.get(`/api/post/activity/${type.value}`, {
      params: { page: page.value, size: 18 },
    });
    if (response.code !== 0) throw new Error(response.message || "Unable to load activity");
    let next = postsFromActivity(response.data, type.value);
    next = await hydratePostAuthors(next);
    next = await attachInteractionStatus(next);
    posts.value = reset ? next : posts.value.concat(next);
    total.value = Number(response.data?.total) || 0;
  } catch (exception) {
    error.value = message(exception);
  } finally {
    loading.value = false;
  }
}

function loadMore() {
  page.value += 1;
  fetchPage(false);
}

function onInteraction(event) {
  posts.value = applyInteraction(posts.value, event);
  const removed = (type.value === "likes" && event.type === "like" && !event.active)
    || (type.value === "favorites" && event.type === "favorite" && !event.active);
  if (removed) {
    posts.value = posts.value.filter((post) => Number(post.id) !== Number(event.postId));
    total.value = Math.max(0, total.value - 1);
  }
}

watch(type, () => fetchPage(true), { immediate: true });
</script>

<style scoped>
.saved-view { max-width: 1120px; margin: 0 auto; }
.saved-head {
  display: flex;
  justify-content: space-between;
  align-items: end;
  gap: 24px;
  margin-bottom: 24px;
}
.back { border: 0; background: transparent; color: var(--blue-700); padding: 0; font-size: 13px; }
.saved-head h2 { margin: 8px 0 4px; color: var(--blue-900); font-size: 30px; }
.saved-head p { margin: 0; font-size: 13px; }
.tabs { display: flex; gap: 6px; padding: 5px; border: 1px solid var(--line); border-radius: 999px; background: #fff; }
.tabs a { padding: 8px 17px; border-radius: 999px; color: var(--muted); font-size: 13px; font-weight: 700; }
.tabs a.on { color: #fff; background: linear-gradient(135deg, var(--blue-700), var(--blue-600)); }
.grid { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 18px; align-items: start; }
.state { padding: 46px 24px; text-align: center; }
.state.error { color: #ad3748; background: #fff4f6; }
.more { text-align: center; margin-top: 24px; }
@media (max-width: 860px) { .grid { grid-template-columns: repeat(2, minmax(0, 1fr)); } }
@media (max-width: 580px) {
  .saved-head { align-items: stretch; flex-direction: column; }
  .tabs { align-self: flex-start; }
  .grid { grid-template-columns: 1fr; }
}
</style>
