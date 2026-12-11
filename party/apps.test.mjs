// node --test apps.test.mjs
import test from "node:test";
import assert from "node:assert/strict";
import { notApp } from "./apps.js";

const req = (headers) => new Request("https://x/v1/rooms/ABC234/ws", { headers });
test("SkyStream Dev's apps are turned away, StreamLah's not", () => {
  assert.equal(notApp(req({ "user-agent": "Dart/3.9 (dart:io)" })), true);
  assert.equal(notApp(req({ "user-agent": "okhttp/4.12.0" })), false);
  assert.equal(notApp(req({ "user-agent": "StreamLah/1 CFNetwork/3826 Darwin/25.0.0" })), false);
  assert.equal(notApp(req({})), false);
});
