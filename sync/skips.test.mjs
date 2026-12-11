// node --test skips.test.mjs
import test from "node:test";
import assert from "node:assert/strict";
import { introDb, introDbBody, PER_ADDRESS, ALL } from "./skips.js";

test("only what IntroDB takes is sent on", () => {
  assert.deepEqual(introDbBody({ segment_type: "intro", imdb_id: "tt0903747", season: 1, episode: 2, start_sec: 30.04, end_sec: 95, extra: "x" }).body,
    { segment_type: "intro", imdb_id: "tt0903747", season: 1, episode: 2, start_sec: 30, end_sec: 95 });
  assert.deepEqual(introDbBody({ segment_type: "outro", imdb_id: "tt0371746", is_movie: true, start_sec: 7140, end_sec: 7560 }).body,
    { segment_type: "outro", imdb_id: "tt0371746", is_movie: true, start_sec: 7140, end_sec: 7560 });
  assert.equal(introDbBody({ segment_type: "post-credits", imdb_id: "tt0903747", season: 1, episode: 1, start_sec: 0, end_sec: 60 }).error, "segment_type");
  assert.equal(introDbBody({ segment_type: "intro", imdb_id: "0903747", season: 1, episode: 1, start_sec: 0, end_sec: 60 }).error, "imdb_id");
  assert.equal(introDbBody({ segment_type: "intro", imdb_id: "tt0903747", season: 1, episode: 1, start_sec: 10, end_sec: 13 }).error, "length");
  assert.equal(introDbBody({ segment_type: "intro", imdb_id: "tt0903747", season: 1, episode: 1, start_sec: 0, end_sec: 400 }).error, "length");
  assert.equal(introDbBody({ segment_type: "recap", imdb_id: "tt0903747", start_sec: 0, end_sec: 60 }).error, "episode");
});

function db(rows) {
  return {
    prepare(sql) {
      return {
        bind(...a) {
          return {
            first: async () => ({ everyone: rows.filter((r) => r.at > a[1]).length, mine: rows.filter((r) => r.at > a[1] && r.who === a[0]).length }),
            run: async () => { if (sql.startsWith("INSERT")) rows.push({ who: a[0], at: a[1] }); },
          };
        },
      };
    },
  };
}
const ask = (body, ip = "1.2.3.4", app = "streamlah") => new Request("https://x/v1/introdb", { method: "POST", headers: { "x-app": app, "cf-connecting-ip": ip }, body: JSON.stringify(body) });
const ep = { segment_type: "intro", imdb_id: "tt0903747", season: 1, episode: 2, start_sec: 30, end_sec: 95 };

test("sent with StreamLah's key, never the app's word", async () => {
  const rows = [], sent = [];
  const send = async (url, o) => { sent.push({ url, o }); return new Response('{"ok":true,"submission":{"status":"accepted"}}', { status: 200 }); };
  const r = await introDb(ask(ep), { DB: db(rows), INTRODB_KEY: "idb_secret" }, send);
  assert.equal(r.status, 200);
  assert.equal(sent[0].url, "https://api.introdb.app/submit");
  assert.equal(sent[0].o.headers["x-api-key"], "idb_secret");
  assert.deepEqual(JSON.parse(sent[0].o.body), ep);
  assert.equal(rows.length, 1);
  assert.ok(!JSON.stringify(rows).includes("1.2.3.4"), "the address isn't kept");
});

test("a few an hour from each address, and all together under IntroDB's limit", async () => {
  const ok = async () => new Response("{}", { status: 200 });
  const rows = [];
  for (let i = 0; i < PER_ADDRESS; i++) assert.equal((await introDb(ask(ep), { DB: db(rows), INTRODB_KEY: "k" }, ok)).status, 200);
  const r = await introDb(ask(ep), { DB: db(rows), INTRODB_KEY: "k" }, ok);
  assert.equal(r.status, 429); assert.equal((await r.json()).scope, "you");
  for (let i = 0; rows.length < ALL; i++) await introDb(ask(ep, `10.0.0.${i}`), { DB: db(rows), INTRODB_KEY: "k" }, ok);
  const all = await introDb(ask(ep, "9.9.9.9"), { DB: db(rows), INTRODB_KEY: "k" }, ok);
  assert.equal(all.status, 429); assert.equal((await all.json()).scope, "all");
});

test("others' apps, a wrong body and StreamLah's key trouble", async () => {
  const never = async () => { throw new Error("sent"); };
  assert.equal((await introDb(ask(ep, "1.1.1.1", "other"), { DB: db([]), INTRODB_KEY: "k" }, never)).status, 403);
  assert.equal((await introDb(ask({ ...ep, end_sec: 31 }), { DB: db([]), INTRODB_KEY: "k" }, never)).status, 400);
  assert.equal((await introDb(ask(ep), { DB: db([]) }, never)).status, 503);
  const refused = async () => new Response('{"error":"Invalid API key"}', { status: 401 });
  assert.equal((await introDb(ask(ep), { DB: db([]), INTRODB_KEY: "k" }, refused)).status, 503);
  const theirs = async () => new Response('{"error":"Episode does not exist for this show."}', { status: 400 });
  const r = await introDb(ask(ep), { DB: db([]), INTRODB_KEY: "k" }, theirs);
  assert.equal(r.status, 400); assert.match((await r.json()).error, /Episode does not exist/);
});
