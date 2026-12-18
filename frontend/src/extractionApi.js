const STARTUP_TIMEOUT = 100_000;
const EXTRACTION_TIMEOUT = 25_000;
const SLOW_EXTRACTION_TIMEOUT = 35_000;

const HTML_FALLBACK_CODES = new Set([
  "ACCESS_BLOCKED", "UPSTREAM_METHOD_REJECTED", "UPSTREAM_TIMEOUT", "NO_READABLE_TEXT", "NETWORK_ERROR",
  "CONTENT_TOO_LARGE", "REQUEST_TIMEOUT",
]);

export function recoveryActions(failure) {
  if (!failure) return { retry: false, upload: false };
  return {
    retry: !failure.file && !failure.slow && Boolean(failure.url) && failure.code === "UPSTREAM_TIMEOUT",
    upload: Boolean(failure.file || (failure.url && HTML_FALLBACK_CODES.has(failure.code))),
  };
}

export function scrapePath(slow = false) {
  return slow ? "/api/scrape?slow=true" : "/api/scrape";
}

export function extractionTimeout(path) {
  return path === "/api/scrape?slow=true" ? SLOW_EXTRACTION_TIMEOUT : EXTRACTION_TIMEOUT;
}

export async function probeBackend(base, signal, timeout = 8_000, fetcher = fetch) {
  try {
    const response = await fetcher(`${base}/api/health`, {
      cache: "no-store",
      signal: AbortSignal.any([signal, AbortSignal.timeout(timeout)]),
    });
    return response.ok && (await response.text()).trim() === "OK";
  } catch {
    signal.throwIfAborted();
    return false;
  }
}

function pause(ms, signal) {
  return new Promise((resolve, reject) => {
    if (signal.aborted) {
      reject(signal.reason);
      return;
    }
    const onAbort = () => {
      clearTimeout(timer);
      reject(signal.reason);
    };
    const timer = setTimeout(() => {
      signal.removeEventListener("abort", onAbort);
      resolve();
    }, ms);
    signal.addEventListener("abort", onAbort, { once: true });
  });
}

// Readiness retries are limited to an active user request. Never retry a scrape automatically.
export async function waitForBackend(base, signal, {
  budget = STARTUP_TIMEOUT, probeTimeout = 8_000, retryDelay = 2_000, fetcher = fetch,
} = {}) {
  const deadline = performance.now() + budget;
  while (performance.now() < deadline) {
    signal.throwIfAborted();
    const remaining = Math.max(1, Math.ceil(deadline - performance.now()));
    if (await probeBackend(base, signal, Math.min(probeTimeout, remaining), fetcher)) return;
    const delay = Math.min(retryDelay, deadline - performance.now());
    if (delay > 0) await pause(delay, signal);
  }
  throw new Error("The server did not become ready. Please try again shortly.");
}

export async function requestExtraction(base, path, options, signal, fetcher = fetch) {
  const requestSignal = AbortSignal.any([signal, AbortSignal.timeout(extractionTimeout(path))]);
  let response;
  let data;
  try {
    response = await fetcher(`${base}${path}`, { ...options, signal: requestSignal });
    data = await response.json();
  } catch (error) {
    signal.throwIfAborted();
    if (requestSignal.aborted) {
      const timeoutError = new Error("The extraction took too long. Please try again or use a saved HTML file.");
      timeoutError.code = "REQUEST_TIMEOUT";
      throw timeoutError;
    }
    if (error instanceof SyntaxError) {
      throw new Error("The server returned an unexpected response. Please try again shortly.");
    }
    throw new Error("Could not contact the extraction server. Check your connection and try again.");
  }
  if (!response.ok) {
    const error = new Error(typeof data?.error === "string" ? data.error : "Unable to extract text.");
    error.code = data?.code;
    throw error;
  }
  if (typeof data?.text !== "string" || !data.text.trim()) {
    const emptyError = new Error("No readable text was found on this webpage.");
    emptyError.code = "NO_READABLE_TEXT";
    throw emptyError;
  }
  return data;
}
