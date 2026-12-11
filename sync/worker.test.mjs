// node --test worker.test.mjs
import test from "node:test";
import assert from "node:assert/strict";
import worker, { notApp, via } from "./worker.js";

const req = (headers) => new Request("https://x/v1/changes?since=0", { headers });
test("SkyStream Dev's apps are turned away, StreamLah's not", async () => {
  assert.equal(notApp(req({ "user-agent": "Dart/3.9 (dart:io)" })), true);
  assert.equal(notApp(req({ "user-agent": "okhttp/4.12.0" })), false);
  assert.equal(notApp(req({ "user-agent": "StreamLah/1 CFNetwork/3826 Darwin/25.0.0" })), false);
  assert.equal(notApp(req({})), false);
  assert.equal(notApp(req({ "user-agent": "Dart/3.9 (dart:io)", "x-app": "streamlah" })), false);
  const r = await worker.fetch(req({ "user-agent": "Dart/3.9 (dart:io)", authorization: "Bearer X" }), {});
  assert.equal(r.status, 403); assert.equal((await r.json()).error, "app");
});

test("which address a device came by", () => {
  assert.equal(via(new Request("https://streamlah-sync.airroom.workers.dev/v1/push")), "new");
  assert.equal(via(new Request("https://skystream-sync.airroom.workers.dev/v1/push")), "old");
});
