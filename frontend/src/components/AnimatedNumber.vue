<template>
  <span>{{ displayValue.toLocaleString() }}</span>
</template>

<script setup>
import { onBeforeUnmount, ref, watch } from "vue";

const props = defineProps({
  value: { type: Number, default: 0 },
  duration: { type: Number, default: 650 },
});

const displayValue = ref(0);
let frame = 0;

function animateTo(nextValue) {
  cancelAnimationFrame(frame);
  const target = Number.isFinite(Number(nextValue)) ? Number(nextValue) : 0;
  const reduceMotion = window.matchMedia?.("(prefers-reduced-motion: reduce)").matches;
  if (reduceMotion || props.duration <= 0) {
    displayValue.value = Math.round(target);
    return;
  }
  const startValue = displayValue.value;
  const difference = target - startValue;
  const startedAt = performance.now();
  const step = (now) => {
    const progress = Math.min(1, (now - startedAt) / props.duration);
    const eased = 1 - Math.pow(1 - progress, 3);
    displayValue.value = Math.round(startValue + difference * eased);
    if (progress < 1) frame = requestAnimationFrame(step);
  };
  frame = requestAnimationFrame(step);
}

watch(() => props.value, animateTo, { immediate: true });
onBeforeUnmount(() => cancelAnimationFrame(frame));
</script>
