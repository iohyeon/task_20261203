import http from "k6/http";
import { check } from "k6";
import exec from "k6/execution";
import { Trend } from "k6/metrics";

const base = (__ENV.BASE_URL || "http://127.0.0.1:8080").replace(/\/$/, "");
if (!/^http:\/\/(?:127\.0\.0\.1|localhost|\[::1\])(?::[0-9]{1,5})?$/.test(base)) {
  throw new Error("BASE_URL must refer to the local demo service");
}

function integer(name, fallback, minimum, maximum) {
  const raw = __ENV[name];
  const value = raw === undefined ? fallback : Number(raw);
  if ((raw !== undefined && !/^[0-9]+$/.test(raw)) ||
      !Number.isSafeInteger(value) || value < minimum || value > maximum) {
    throw new Error(name + " is outside its allowed range");
  }
  return value;
}

const rate = integer("RATE", 5, 1, Number.MAX_SAFE_INTEGER);
const page = integer("PAGE", 0, 0, 2147483647);
const size = integer("PAGE_SIZE", 20, 1, 50);
const mode = __ENV.MODE || "mixed";
if (!["mixed", "list", "detail"].includes(mode)) {
  throw new Error("MODE must be mixed, list, or detail");
}
const sort = __ENV.SORT || "asc";
if (!["asc", "desc"].includes(sort)) {
  throw new Error("SORT must be asc or desc");
}
const ids = (__ENV.MEMBER_IDS || "m001,m002,m003").split(",");
if (!ids.every((id) => /^[a-zA-Z0-9_-]{1,64}$/.test(id))) {
  throw new Error("MEMBER_IDS must contain valid demo IDs");
}

const listLatency = new Trend("member_list_ms", true);
const detailLatency = new Trend("member_detail_ms", true);

export const options = {
  scenarios: {
    member_reads: {
      executor: "constant-arrival-rate",
      rate,
      timeUnit: "1s",
      duration: __ENV.DURATION || "60s",
      preAllocatedVUs: integer("VUS", 10, 1, Number.MAX_SAFE_INTEGER),
    },
  },
  summaryTrendStats: ["count", "p(50)", "p(95)", "p(99)", "max"],
  thresholds: {
    checks: ["rate==1"],
    http_req_failed: ["rate==0"],
    dropped_iterations: ["count==0"],
  },
};

export default function () {
  const i = exec.scenario.iterationInTest;
  const list = mode === "list" || (mode === "mixed" && i % 10 < 7);
  const id = ids[i % ids.length];
  const path = list ? "/api/members" : "/api/member";
  const query = list ? "?page=" + page + "&size=" + size + "&sort=" + sort : "?id=" + id;
  const response = http.get(base + path + query, {
    tags: { name: path },
    redirects: 0,
    timeout: "5s",
  });
  (list ? listLatency : detailLatency).add(response.timings.duration);

  let payload;
  if (response.status === 200) {
    try {
      payload = response.json();
    } catch (_) {
      payload = undefined;
    }
  }
  check(response, {
    "responds with HTTP 200": (r) => r.status === 200,
    "contains the expected demo result": () => list
      ? payload && Array.isArray(payload.members) && payload.members.length > 0
      : payload && payload.id === id && payload.group !== undefined,
  });
}
