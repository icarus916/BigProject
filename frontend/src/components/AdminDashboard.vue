<template>
  <section class="dashboard" aria-labelledby="dashboard-title">
    <div class="dashboard-heading">
      <div>
        <div class="eyebrow">PLATFORM OVERVIEW</div>
        <h1 id="dashboard-title" class="serif">运营数据概览</h1>
        <p class="muted">关注平台规模、用户活跃和服务运行情况</p>
      </div>
      <div class="refresh-state">
        <span class="live-dot" aria-hidden="true"></span>
        <span>{{ refreshing ? "正在更新" : "自动刷新" }}</span>
        <span v-if="lastUpdated" class="muted">{{ lastUpdated }}</span>
      </div>
    </div>

    <div v-if="dashboardError" class="dashboard-warning">{{ dashboardError }}</div>

    <div class="metric-grid">
      <article v-for="(card, index) in metricCards" :key="card.key" class="card metric-card" :style="{ '--delay': `${index * 70}ms` }">
        <div class="metric-topline">
          <span class="metric-label">{{ card.label }}</span>
          <span class="metric-icon" :class="card.tone" aria-hidden="true">{{ card.icon }}</span>
        </div>
        <div class="metric-value serif">
          <AnimatedNumber :value="card.value" />
        </div>
        <div class="metric-context">
          <span v-if="card.delta !== null" class="delta" :class="deltaClass(card.delta)">
            {{ deltaText(card.delta) }}
          </span>
          <span class="muted">{{ card.context }}</span>
        </div>
        <svg v-if="card.sparkline?.length > 1" class="sparkline" viewBox="0 0 160 32" role="img" :aria-label="`${card.label}近期变化`">
          <polyline :points="sparklinePoints(card.sparkline)" />
        </svg>
        <div v-else class="sparkline-empty muted">暂无历史趋势</div>
      </article>
    </div>

    <div class="dashboard-grid">
      <article class="card trend-card">
        <div class="panel-title-row">
          <div>
            <h2 class="serif">平台活跃趋势</h2>
            <p class="muted">新增用户、内容互动与聊天消息的真实变化</p>
          </div>
          <div class="range-switch" aria-label="趋势时间范围">
            <button v-for="option in rangeOptions" :key="option.value" type="button"
                    :class="{ active: selectedRange === option.value }"
                    :aria-pressed="selectedRange === option.value"
                    @click="selectRange(option.value)">{{ option.label }}</button>
          </div>
        </div>
        <div ref="chartElement" class="trend-chart" role="img" aria-label="平台活跃趋势折线图"></div>
      </article>

      <article class="card health-card">
        <div class="panel-title-row">
          <div>
            <h2 class="serif">系统运行状态</h2>
            <p class="muted">基础设施与微服务可用性</p>
          </div>
          <span class="health-summary" :class="{ warning: healthLoaded && unhealthyCount > 0 }">
            {{ !healthLoaded ? "检查中" : unhealthyCount ? `${unhealthyCount} 项异常` : "全部正常" }}
          </span>
        </div>
        <div class="health-list">
          <div v-for="service in healthItems" :key="service.key" class="health-row">
            <span class="health-dot" :class="!service.checked ? 'checking' : service.ok ? 'healthy' : 'unhealthy'" aria-hidden="true"></span>
            <span>{{ service.label }}</span>
            <span class="health-status">{{ !service.checked ? "检查中" : service.ok ? "正常" : "异常" }}</span>
          </div>
        </div>
        <div class="health-foot muted">状态每 15 秒检查一次；异常不会影响历史数据展示。</div>
      </article>
    </div>
  </section>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref } from "vue";
import * as echarts from "echarts/core";
import { LineChart } from "echarts/charts";
import { AxisPointerComponent, GridComponent, LegendComponent, TooltipComponent } from "echarts/components";
import { CanvasRenderer } from "echarts/renderers";
import api from "../api";
import AnimatedNumber from "./AnimatedNumber.vue";

echarts.use([LineChart, AxisPointerComponent, GridComponent, LegendComponent, TooltipComponent, CanvasRenderer]);

const userStats = reactive({});
const postStats = reactive({});
const chatStats = reactive({});
const health = reactive({});
const chartElement = ref(null);
const selectedRange = ref("7d");
const refreshing = ref(false);
const healthLoaded = ref(false);
const dashboardError = ref("");
const lastUpdated = ref("");
const trendPoints = ref([]);
let chart = null;
let refreshTimer = 0;
let trendTick = 0;
const handleResize = () => chart?.resize();

const rangeOptions = [
  { value: "24h", label: "24 小时" },
  { value: "7d", label: "7 天" },
  { value: "30d", label: "30 天" },
];

const metricCards = computed(() => {
  const activityToday = number(postStats.postsToday) + number(postStats.interactionsToday) + number(chatStats.messagesToday);
  const activityYesterday = number(postStats.postsYesterday) + number(postStats.interactionsYesterday) + number(chatStats.messagesYesterday);
  const attention = number(chatStats.openReports) + number(chatStats.outboxBacklog)
    + number(chatStats.pendingFriendRequests) + number(chatStats.activeRestrictions);
  return [
    {
      key: "users", label: "注册用户", icon: "人", tone: "blue",
      value: number(userStats.totalUsers),
      delta: number(userStats.newUsersToday) - number(userStats.newUsersYesterday),
      context: `今日新增 ${number(userStats.newUsersToday)}`,
      sparkline: trendPoints.value.map((point) => point.newUsers),
    },
    {
      key: "online", label: "当前在线", icon: "●", tone: "green",
      value: number(userStats.onlineUsers), delta: null,
      context: "实时会话用户",
      sparkline: [],
    },
    {
      key: "activity", label: "今日活跃事件", icon: "↗", tone: "gold",
      value: activityToday, delta: activityToday - activityYesterday,
      context: "发帖、互动与消息",
      sparkline: trendPoints.value.map((point) => point.interactions + point.messages + point.posts),
    },
    {
      key: "attention", label: "待处理事项", icon: "!", tone: attention ? "red" : "green",
      value: attention, delta: null,
      context: `举报 ${number(chatStats.openReports)} · 积压 ${number(chatStats.outboxBacklog)}`,
      sparkline: [],
    },
  ];
});

const healthLabels = {
  gateway: "API 网关", database: "MySQL 数据库", redis: "Redis 缓存",
  rabbitmq: "RabbitMQ 消息队列", nacos: "Nacos 注册中心",
  userService: "用户服务", postService: "内容服务",
  recommendService: "推荐服务", chatService: "聊天服务",
};
const healthItems = computed(() => Object.entries(healthLabels).map(([key, label]) => ({
  key, label, checked: Object.prototype.hasOwnProperty.call(health, key), ok: health[key] === true,
})));
const unhealthyCount = computed(() => healthItems.value.filter((item) => item.checked && !item.ok).length);

function number(value) {
  const parsed = Number(value);
  return Number.isFinite(parsed) ? parsed : 0;
}

function deltaClass(delta) {
  return delta > 0 ? "up" : delta < 0 ? "down" : "flat";
}

function deltaText(delta) {
  if (delta > 0) return `较昨日 +${delta}`;
  if (delta < 0) return `较昨日 ${delta}`;
  return "与昨日持平";
}

function sparklinePoints(values) {
  const source = values?.length > 1 ? values.slice(-12).map(number) : [0, 0];
  const min = Math.min(...source);
  const max = Math.max(...source);
  const span = max - min || 1;
  return source.map((value, index) => {
    const x = index * 160 / (source.length - 1);
    const y = 28 - ((value - min) / span) * 22;
    return `${x.toFixed(1)},${y.toFixed(1)}`;
  }).join(" ");
}

async function requestData(url, params) {
  const response = await api.get(url, { params });
  if (response.code !== 0) throw new Error(response.message || "数据加载失败");
  return response.data || {};
}

async function refreshSummary() {
  if (document.hidden) return;
  refreshing.value = true;
  const results = await Promise.allSettled([
    requestData("/api/admin/stats"),
    requestData("/api/post/admin/stats"),
    requestData("/api/chat-admin/stats"),
    requestData("/api/chat-admin/health"),
  ]);
  const targets = [userStats, postStats, chatStats, health];
  let failures = 0;
  results.forEach((result, index) => {
    if (result.status === "fulfilled") {
      Object.assign(targets[index], result.value);
      if (index === 3) healthLoaded.value = true;
    }
    else failures += 1;
  });
  dashboardError.value = failures ? `${failures} 组数据暂时无法更新，已保留最近一次结果。` : "";
  lastUpdated.value = new Date().toLocaleTimeString([], { hour: "2-digit", minute: "2-digit", second: "2-digit" });
  refreshing.value = false;
}

async function refreshTrend() {
  const range = selectedRange.value;
  try {
    const [users, posts, messages] = await Promise.all([
      requestData("/api/admin/stats/trend", { range }),
      requestData("/api/post/admin/stats/trend", { range }),
      requestData("/api/chat-admin/stats/trend", { range }),
    ]);
    if (range !== selectedRange.value) return;
    const postByTime = new Map((posts.points || []).map((point) => [point.timestamp, point]));
    const messageByTime = new Map((messages.points || []).map((point) => [point.timestamp, point]));
    trendPoints.value = (users.points || []).map((point) => ({
      ...point,
      posts: number(postByTime.get(point.timestamp)?.posts),
      interactions: number(postByTime.get(point.timestamp)?.interactions),
      messages: number(messageByTime.get(point.timestamp)?.messages),
    }));
    updateChart();
  } catch (exception) {
    dashboardError.value = exception.response?.data?.message || exception.message || "趋势数据加载失败";
  }
}

function updateChart() {
  if (!chart) return;
  const styles = getComputedStyle(document.documentElement);
  const blue = styles.getPropertyValue("--blue-700").trim() || "#1e5fa8";
  const gold = styles.getPropertyValue("--gold").trim() || "#c9a86a";
  const muted = styles.getPropertyValue("--muted").trim() || "#6b7d8f";
  const line = styles.getPropertyValue("--line").trim() || "#e2ecf5";
  const points = trendPoints.value;
  const categoryAxis = (showLabels, gridIndex) => ({
    type: "category", gridIndex, boundaryGap: false, data: points.map((point) => point.label),
    axisLine: { lineStyle: { color: line } }, axisTick: { show: false },
    axisLabel: { show: showLabels, color: muted, hideOverlap: true },
  });
  const valueAxis = (name, gridIndex) => ({
    type: "value", gridIndex, minInterval: 1, splitNumber: 2, name,
    nameLocation: "middle", nameGap: 34, nameTextStyle: { color: muted, fontSize: 10 },
    axisLine: { show: false }, axisTick: { show: false }, axisLabel: { color: muted, fontSize: 10 },
    splitLine: { lineStyle: { color: line } },
  });
  chart.setOption({
    animationDuration: 850,
    animationDurationUpdate: 520,
    animationEasingUpdate: "cubicOut",
    color: [blue, "#3b8f73", gold],
    tooltip: { trigger: "axis", axisPointer: { type: "line" }, backgroundColor: "rgba(16,58,99,.94)", borderWidth: 0, textStyle: { color: "#fff" } },
    axisPointer: { link: [{ xAxisIndex: "all" }] },
    legend: { bottom: 0, textStyle: { color: muted }, itemWidth: 18, itemHeight: 3 },
    grid: [
      { left: 68, right: 20, top: 12, height: 62 },
      { left: 68, right: 20, top: 91, height: 62 },
      { left: 68, right: 20, top: 170, height: 62 },
    ],
    xAxis: [categoryAxis(false, 0), categoryAxis(false, 1), categoryAxis(true, 2)],
    yAxis: [valueAxis("新增用户", 0), valueAxis("内容互动", 1), valueAxis("聊天消息", 2)],
    series: [
      { name: "新增用户", type: "line", xAxisIndex: 0, yAxisIndex: 0, smooth: 0.35, symbol: "circle", symbolSize: 5, data: points.map((point) => point.newUsers), lineStyle: { width: 2.5 } },
      { name: "内容互动", type: "line", xAxisIndex: 1, yAxisIndex: 1, smooth: 0.35, symbol: "diamond", symbolSize: 5, data: points.map((point) => point.interactions), lineStyle: { width: 2.5 } },
      { name: "聊天消息", type: "line", xAxisIndex: 2, yAxisIndex: 2, smooth: 0.35, symbol: "triangle", symbolSize: 6, data: points.map((point) => point.messages), lineStyle: { width: 2.5 } },
    ],
  });
}

async function selectRange(range) {
  if (range === selectedRange.value) return;
  selectedRange.value = range;
  await refreshTrend();
}

function onVisibilityChange() {
  if (!document.hidden) Promise.all([refreshSummary(), refreshTrend()]);
}

async function refresh() {
  await refreshSummary();
}

defineExpose({ refresh });

onMounted(async () => {
  await nextTick();
  chart = echarts.init(chartElement.value);
  await Promise.all([refreshSummary(), refreshTrend()]);
  refreshTimer = window.setInterval(() => {
    refreshSummary();
    trendTick += 1;
    if (trendTick % 4 === 0) refreshTrend();
  }, 15000);
  window.addEventListener("resize", handleResize);
  document.addEventListener("visibilitychange", onVisibilityChange);
});

onBeforeUnmount(() => {
  window.clearInterval(refreshTimer);
  document.removeEventListener("visibilitychange", onVisibilityChange);
  if (chart) {
    window.removeEventListener("resize", handleResize);
    chart.dispose();
  }
});
</script>

<style scoped>
.dashboard { margin-bottom: 24px; }
.dashboard-heading { display: flex; align-items: flex-end; justify-content: space-between; gap: 20px; margin-bottom: 18px; }
.eyebrow { color: var(--blue-600); font-size: 10px; letter-spacing: 2px; font-weight: 700; margin-bottom: 5px; }
.dashboard-heading h1 { margin: 0; color: var(--blue-900); font-size: 28px; }
.dashboard-heading p { margin: 6px 0 0; font-size: 13px; }
.refresh-state { display: flex; align-items: center; gap: 7px; font-size: 12px; color: var(--blue-700); }
.live-dot { width: 8px; height: 8px; border-radius: 50%; background: #3b8f73; box-shadow: 0 0 0 0 rgba(59,143,115,.35); animation: live-pulse 2.2s infinite; }
.dashboard-warning { margin-bottom: 12px; padding: 9px 12px; border-radius: 10px; color: #8a5a18; background: #fff6e8; border: 1px solid #f1d9ad; font-size: 12px; }
.metric-grid { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 14px; margin-bottom: 16px; }
.metric-card { position: relative; min-width: 0; padding: 18px 18px 14px; overflow: hidden; animation: card-rise .55s cubic-bezier(.2,.8,.2,1) both; animation-delay: var(--delay); }
.metric-topline { display: flex; justify-content: space-between; align-items: center; gap: 10px; }
.metric-label { color: var(--muted); font-size: 12px; }
.metric-icon { width: 28px; height: 28px; border-radius: 9px; display: inline-flex; align-items: center; justify-content: center; font-size: 12px; font-weight: 700; }
.metric-icon.blue { color: var(--blue-700); background: var(--blue-50); }
.metric-icon.green { color: #2f7c60; background: #eaf7f1; }
.metric-icon.gold { color: #8a6d2e; background: #f8f0dd; }
.metric-icon.red { color: #a63643; background: #fff0f2; }
.metric-value { color: var(--blue-900); font-size: 32px; margin: 10px 0 7px; line-height: 1; }
.metric-context { min-height: 18px; display: flex; align-items: center; flex-wrap: wrap; gap: 7px; font-size: 11px; }
.delta { padding: 2px 6px; border-radius: 999px; }
.delta.up { color: #287052; background: #eaf7f1; }
.delta.down { color: #a63643; background: #fff0f2; }
.delta.flat { color: var(--muted); background: #f0f4f7; }
.sparkline { width: 100%; height: 28px; margin-top: 8px; overflow: visible; }
.sparkline polyline { fill: none; stroke: var(--blue-400); stroke-width: 2; stroke-linecap: round; stroke-linejoin: round; vector-effect: non-scaling-stroke; }
.sparkline-empty { height: 28px; margin-top: 8px; display: flex; align-items: flex-end; font-size: 9px; }
.dashboard-grid { display: grid; grid-template-columns: minmax(0, 2fr) minmax(280px, .9fr); gap: 16px; }
.trend-card, .health-card { padding: 20px; }
.panel-title-row { display: flex; align-items: flex-start; justify-content: space-between; gap: 14px; }
.panel-title-row h2 { margin: 0; color: var(--blue-900); font-size: 17px; }
.panel-title-row p { margin: 5px 0 0; font-size: 11px; }
.range-switch { display: flex; gap: 5px; padding: 3px; border: 1px solid var(--line); border-radius: 999px; background: var(--blue-50); }
.range-switch button { border: 0; border-radius: 999px; padding: 5px 10px; color: var(--muted); background: transparent; font-size: 11px; }
.range-switch button.active { color: #fff; background: var(--blue-700); }
.trend-chart { width: 100%; height: 300px; margin-top: 8px; }
.health-summary { flex: none; border-radius: 999px; padding: 4px 9px; color: #287052; background: #eaf7f1; font-size: 10px; }
.health-summary.warning { color: #a63643; background: #fff0f2; }
.health-list { margin-top: 17px; display: grid; gap: 3px; }
.health-row { display: grid; grid-template-columns: 10px minmax(0, 1fr) auto; align-items: center; gap: 9px; padding: 7px 0; border-bottom: 1px solid var(--line); font-size: 12px; }
.health-dot { width: 7px; height: 7px; border-radius: 50%; }
.health-dot.healthy { background: #3b8f73; }
.health-dot.unhealthy { background: #bd4654; }
.health-dot.checking { background: var(--blue-200); }
.health-status { color: var(--muted); font-size: 10px; }
.health-foot { margin-top: 14px; font-size: 10px; line-height: 1.5; }
@keyframes card-rise { from { opacity: 0; transform: translateY(12px); } to { opacity: 1; transform: translateY(0); } }
@keyframes live-pulse { 0%, 100% { box-shadow: 0 0 0 0 rgba(59,143,115,.28); } 50% { box-shadow: 0 0 0 6px rgba(59,143,115,0); } }
@media (max-width: 1000px) { .metric-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); } .dashboard-grid { grid-template-columns: 1fr; } }
@media (max-width: 620px) { .dashboard-heading { align-items: flex-start; flex-direction: column; } .metric-grid { grid-template-columns: 1fr; } .panel-title-row { flex-direction: column; } .range-switch { width: 100%; } .range-switch button { flex: 1; } .trend-chart { height: 260px; } }
@media (prefers-reduced-motion: reduce) { .metric-card, .live-dot { animation: none; } }
</style>
