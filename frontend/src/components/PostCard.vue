<template>
  <article class="card post" :class="{ compact }" @click="$router.push(`/post/${post.id}`)">
    <TopicImage :field="post.field" :height="compact ? '132px' : '170px'" />
    <div class="body">
      <p class="content">{{ post.content }}</p>
      <div class="tags">
        <span class="tag">{{ post.field }}</span>
      </div>
      <div class="author">
        <img :src="post.authorAvatar || fallback" class="avatar" @error="onErr" />
        <div class="meta">
          <div class="name">{{ post.authorName || 'User #' + post.authorId }}</div>
          <div class="muted pos">{{ post.authorPosition }}</div>
        </div>
      </div>
      <div class="stats">
        <button
          class="stat"
          :class="{ on: localLiked }"
          :disabled="likeBusy"
          :aria-pressed="localLiked"
          title="Like"
          @click.stop="toggleLike"
        >
          <span class="stat-icon">{{ localLiked ? '♥' : '♡' }}</span>
          {{ likeCount }}
        </button>
        <button
          class="stat"
          :class="{ on: localFavorited }"
          :disabled="favoriteBusy"
          :aria-pressed="localFavorited"
          title="Save"
          @click.stop="toggleFavorite"
        >
          <span class="stat-icon star">{{ localFavorited ? '★' : '☆' }}</span>
          {{ favoriteCount }}
        </button>
        <span class="comment muted"><span class="stat-icon">◌</span> {{ post.commentCount || 0 }}</span>
      </div>
      <div v-if="actionError" class="action-error">{{ actionError }}</div>
    </div>
  </article>
</template>

<script setup>
import { ref, watch } from "vue";
import api from "../api";

const props = defineProps({
  post: { type: Object, required: true },
  liked: { type: Boolean, default: false },
  favorited: { type: Boolean, default: false },
  compact: { type: Boolean, default: false },
});
const emit = defineEmits(["interaction"]);

const localLiked = ref(false);
const localFavorited = ref(false);
const likeCount = ref(0);
const favoriteCount = ref(0);
const likeBusy = ref(false);
const favoriteBusy = ref(false);
const actionError = ref("");

const fallback =
  "data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' width='60' height='60'%3E%3Crect width='60' height='60' fill='%232a6fb5'/%3E%3C/svg%3E";

function onErr(e) {
  e.target.src = fallback;
}

function syncFromProps() {
  localLiked.value = Boolean(props.liked);
  localFavorited.value = Boolean(props.favorited);
  likeCount.value = Number(props.post.likeCount) || 0;
  favoriteCount.value = Number(props.post.favoriteCount) || 0;
}

function notify(type, active) {
  emit("interaction", {
    postId: props.post.id,
    type,
    active,
    liked: localLiked.value,
    favorited: localFavorited.value,
    likeCount: likeCount.value,
    favoriteCount: favoriteCount.value,
  });
}

async function toggleLike() {
  if (likeBusy.value) return;
  likeBusy.value = true;
  actionError.value = "";
  try {
    const response = await api.post(`/api/post/${props.post.id}/like`);
    if (response.code !== 0) throw new Error(response.message || "Unable to update like");
    const next = Boolean(response.data);
    if (next !== localLiked.value) likeCount.value = Math.max(0, likeCount.value + (next ? 1 : -1));
    localLiked.value = next;
    notify("like", next);
  } catch (error) {
    actionError.value = error?.response?.data?.message || error.message || "Unable to update like";
  } finally {
    likeBusy.value = false;
  }
}

async function toggleFavorite() {
  if (favoriteBusy.value) return;
  favoriteBusy.value = true;
  actionError.value = "";
  try {
    const response = await api.post(`/api/post/${props.post.id}/favorite`);
    if (response.code !== 0) throw new Error(response.message || "Unable to update saved post");
    const next = Boolean(response.data);
    if (next !== localFavorited.value) {
      favoriteCount.value = Math.max(0, favoriteCount.value + (next ? 1 : -1));
    }
    localFavorited.value = next;
    notify("favorite", next);
  } catch (error) {
    actionError.value = error?.response?.data?.message || error.message || "Unable to update saved post";
  } finally {
    favoriteBusy.value = false;
  }
}

watch(
  () => [props.post.id, props.post.likeCount, props.post.favoriteCount, props.liked, props.favorited],
  syncFromProps,
  { immediate: true }
);
</script>

<style scoped>
.post {
  overflow: hidden;
  cursor: pointer;
  transition: transform 0.18s ease, box-shadow 0.18s ease;
  display: flex;
  flex-direction: column;
}
.post:hover { transform: translateY(-4px); box-shadow: var(--shadow-lg); }
.body { padding: 14px 16px 16px; display: flex; flex-direction: column; gap: 10px; }
.content {
  margin: 0;
  font-size: 14.5px;
  line-height: 1.55;
  color: var(--ink);
  display: -webkit-box;
  -webkit-line-clamp: 3;
  -webkit-box-orient: vertical;
  overflow: hidden;
}
.tags { display: flex; gap: 6px; flex-wrap: wrap; }
.author { display: flex; align-items: center; gap: 10px; margin-top: 2px; }
.avatar { width: 36px; height: 36px; border-radius: 50%; object-fit: cover; border: 1px solid var(--line); }
.name { font-size: 13px; font-weight: 600; }
.pos { font-size: 11px; max-width: 200px; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.stats { display: flex; align-items: center; gap: 6px; border-top: 1px solid var(--line); padding-top: 10px; }
.stat {
  min-width: 48px;
  border: 0;
  border-radius: 999px;
  background: transparent;
  color: var(--muted);
  padding: 5px 8px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 4px;
  font-size: 12px;
  transition: color 0.15s ease, background 0.15s ease, transform 0.15s ease;
}
.stat:hover { color: var(--blue-700); background: var(--blue-50); transform: translateY(-1px); }
.stat.on { color: #d74764; background: #fff0f4; }
.stat:disabled { opacity: 0.55; cursor: wait; }
.stat-icon { font-size: 16px; line-height: 1; }
.stat-icon.star { color: #c5922e; }
.comment { margin-left: auto; display: inline-flex; align-items: center; gap: 3px; font-size: 12px; }
.action-error { color: #ad3748; font-size: 11px; line-height: 1.35; }
.compact .body { padding: 12px; gap: 8px; }
.compact .content { -webkit-line-clamp: 2; font-size: 13px; }
.compact .author { margin-top: 0; }
.compact .avatar { width: 30px; height: 30px; }
.compact .pos { display: none; }
</style>
