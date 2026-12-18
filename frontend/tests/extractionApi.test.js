import { test } from "node:test";
import assert from "node:assert/strict";
import { probeBackend, waitForBackend, requestExtraction, recoveryActions, scrapePath, extractionTimeout } from "../src/extractionApi.js";

const signal = () => new AbortController().signal;

test("Render startup HTML is not mistaken for a healthy backend", async () => {
  assert.equal(await probeBackend("", signal(), 100, async () => new Response("<html>Starting</html>")), false);
});

test("readiness retries until text OK without sending scrape requests", async () => {
  let calls = 0;
  await waitForBackend("", signal(), {
    budget: 500, retryDelay: 1,
    fetcher: async (url) => {
      assert.equal(url, "/api/health");
      return new Response(++calls === 3 ? "OK" : "<html>Starting</html>");
    },
  });
  assert.equal(calls, 3);
});

test("readiness failure is bounded", async () => {
  await assert.rejects(waitForBackend("", signal(), {
    budget: 20, retryDelay: 1, fetcher: async () => new Response("Unavailable", { status: 503 }),
  }), /did not become ready/);
});

test("readiness can be cancelled", async () => {
  const controller = new AbortController();
  const result = waitForBackend("", controller.signal, {
    budget: 1000, retryDelay: 100, fetcher: async () => new Response("Unavailable", { status: 503 }),
  });
  controller.abort();
  await assert.rejects(result, { name: "AbortError" });
});

test("website error message and code are preserved", async () => {
  await assert.rejects(requestExtraction("", "/api/scrape", { method: "POST" }, signal(),
    async () => Response.json({ code: "ACCESS_BLOCKED", error: "Website blocked access" }, { status: 403 })),
  { message: "Website blocked access", code: "ACCESS_BLOCKED" });
});

test("valid extraction is submitted exactly once", async () => {
  let calls = 0;
  const result = await requestExtraction("", "/api/scrape", { method: "POST" }, signal(), async (_, options) => {
    assert.equal(options.method, "POST");
    calls++;
    return Response.json({ text: "Readable page", title: "Example" });
  });
  assert.equal(result.text, "Readable page");
  assert.equal(calls, 1);
});

test("unexpected gateway HTML is reported clearly", async () => {
  await assert.rejects(requestExtraction("", "/api/scrape", {}, signal(), async () => new Response("<html>Sleeping</html>")),
    /unexpected response/);
});

test("recovery choices depend on the actual failure, not just any error", () => {
  const url = "https://example.com/article";
  assert.deepEqual(recoveryActions(null), { retry: false, upload: false });
  assert.deepEqual(recoveryActions({ url, code: "INVALID_URL" }), { retry: false, upload: false });
  assert.deepEqual(recoveryActions({ url, code: "ACCESS_BLOCKED" }), { retry: false, upload: true });
  assert.deepEqual(recoveryActions({ url, code: "UPSTREAM_RATE_LIMIT" }), { retry: false, upload: false });
  assert.deepEqual(recoveryActions({ url, code: "UPSTREAM_TIMEOUT" }), { retry: true, upload: true });
  assert.deepEqual(recoveryActions({ url, code: "UPSTREAM_TIMEOUT", slow: true }), { retry: false, upload: true });
  assert.deepEqual(recoveryActions({ file: true, code: "NO_READABLE_TEXT" }), { retry: false, upload: true });
});

test("explicit slow retry uses the longer timeout without automatically repeating the POST", async () => {
  assert.equal(scrapePath(), "/api/scrape");
  const slowPath = scrapePath(true);
  assert.equal(slowPath, "/api/scrape?slow=true");
  assert.ok(extractionTimeout(slowPath) > extractionTimeout(scrapePath()));
  let calls = 0;
  const result = await requestExtraction("", slowPath, { method: "POST" }, signal(), async (url) => {
    assert.equal(url, slowPath);
    calls++;
    return Response.json({ text: "Slow but readable page" });
  });
  assert.equal(calls, 1);
  assert.equal(result.text, "Slow but readable page");
});

test("HTTP 405 offers saved HTML without retrying or changing the remote request method", async () => {
  const url = "https://example.com/article";
  assert.deepEqual(recoveryActions({ url, code: "UPSTREAM_METHOD_REJECTED" }), { retry: false, upload: true });
  let calls = 0;
  await assert.rejects(requestExtraction("", scrapePath(), { method: "POST" }, signal(), async () => {
    calls++;
    return Response.json({ code: "UPSTREAM_METHOD_REJECTED", error: "Remote GET rejected (HTTP 405)" }, { status: 502 });
  }), { code: "UPSTREAM_METHOD_REJECTED" });
  assert.equal(calls, 1);
});
