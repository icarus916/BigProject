<template>
  <div class="publish">
    <div class="card panel">
      <h2 class="serif">New Post</h2>
      <p class="muted">Share a thought or observation.</p>

      <label>Topic</label>
      <div class="fields">
        <button v-for="f in fields" :key="f" class="fchip" :class="{ on: field === f }" @click="field = f">
          {{ f }}
        </button>
      </div>

      <label>Content</label>
      <textarea class="input area" v-model="content" rows="4" maxlength="280"
                placeholder="A sentence or two is enough — e.g. Preventive care is the highest-return investment we keep underfunding."></textarea>
      <div class="count muted">{{ content.length }}/280</div>

      <label>Tags (space-separated, optional)</label>
      <input class="input" v-model="tags" placeholder="#Research #Policy" />

      <div class="preview">
        <span class="muted">Preview</span>
        <TopicImage :field="field" height="120px" />
      </div>

      <button class="btn" :disabled="!content.trim() || loading" @click="publish">
        {{ loading ? 'Publishing…' : 'Publish' }}
      </button>
      <p v-if="error" class="error" role="alert">{{ error }}</p>
    </div>

    <Teleport to="body">
      <div v-if="showSuccess" class="success-layer" role="dialog" aria-modal="true" aria-labelledby="publish-success-title">
        <div class="success-dialog card">
          <div class="success-mark">✓</div>
          <h3 id="publish-success-title" class="serif">Published successfully</h3>
          <p class="muted">Your post is live. Returning to Discover…</p>
          <button class="btn sm" @click="goToDiscover">Back to Discover now</button>
        </div>
      </div>
    </Teleport>
  </div>
</template>

<script setup>
import { onBeforeUnmount, ref } from "vue";
import { useRouter } from "vue-router";
import api from "../api";
import TopicImage from "../components/TopicImage.vue";
import { TOPICS } from "../constants/topics";

const fields = TOPICS;
const field = ref(fields[5]);
const content = ref("");
const tags = ref("");
const loading = ref(false);
const error = ref("");
const showSuccess = ref(false);
const router = useRouter();
let redirectTimer;

async function publish() {
  if (!content.value.trim() || loading.value) return;
  loading.value = true;
  error.value = "";
  try {
    const r = await api.post("/api/post/publish", {
      field: field.value, content: content.value.trim(), tags: tags.value.trim(),
    });
    if (r.code === 0) {
      showSuccess.value = true;
      redirectTimer = window.setTimeout(goToDiscover, 1400);
    } else {
      error.value = r.message || "The post could not be published.";
    }
  } catch (exception) {
    error.value = exception?.response?.data?.message
      || exception?.message
      || "The post could not be published. Please try again.";
  } finally {
    loading.value = false;
  }
}

function goToDiscover() {
  if (redirectTimer) window.clearTimeout(redirectTimer);
  redirectTimer = undefined;
  router.replace("/discover");
}

onBeforeUnmount(() => {
  if (redirectTimer) window.clearTimeout(redirectTimer);
});
</script>

<style scoped>
.publish { display: flex; justify-content: center; }
.panel { width: 640px; max-width: 100%; padding: 30px; display: flex; flex-direction: column; gap: 8px; }
h2 { margin: 0; color: var(--blue-900); }
label { font-size: 13px; color: var(--muted); margin-top: 14px; font-weight: 600; }
.fields { display: flex; flex-wrap: wrap; gap: 8px; }
.fchip {
  border: 1px solid var(--line); background: #fff; border-radius: 999px; padding: 7px 13px;
  font-size: 12.5px; color: var(--muted);
}
.fchip.on { background: var(--blue-50); color: var(--blue-700); border-color: var(--blue-200); font-weight: 600; }
.area { resize: vertical; line-height: 1.6; font-family: var(--serif); }
.count { font-size: 12px; text-align: right; }
.preview { margin: 12px 0; border-radius: 12px; overflow: hidden; border: 1px solid var(--line); }
.preview .muted { display: block; padding: 8px 12px; font-size: 12px; }
.btn { margin-top: 18px; }
.error { margin: 8px 0 0; color: #ad3748; font-size: 13px; line-height: 1.5; }
.success-layer {
  position: fixed;
  inset: 0;
  z-index: 1000;
  display: grid;
  place-items: center;
  padding: 24px;
  background: rgba(13, 39, 66, 0.42);
  backdrop-filter: blur(7px);
}
.success-dialog { width: min(390px, 100%); padding: 30px; text-align: center; animation: pop-in 0.22s ease-out; }
.success-mark {
  width: 58px;
  height: 58px;
  margin: 0 auto 14px;
  border-radius: 50%;
  display: grid;
  place-items: center;
  color: #fff;
  font-size: 28px;
  font-weight: 800;
  background: linear-gradient(135deg, #2a8c68, #61b58e);
  box-shadow: 0 12px 28px rgba(42, 140, 104, 0.28);
}
.success-dialog h3 { margin: 0; color: var(--blue-900); font-size: 23px; }
.success-dialog p { margin: 8px 0 0; font-size: 13px; }
.success-dialog .btn { margin-top: 20px; }
@keyframes pop-in {
  from { opacity: 0; transform: translateY(10px) scale(0.97); }
  to { opacity: 1; transform: translateY(0) scale(1); }
}
</style>
