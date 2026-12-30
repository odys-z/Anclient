/**
 * The legacy example's test, in node, without a browser: npm run test:legacy. The example: legacy-entry.ts,
 * importing semantier's legacy.ts, built by webpack.legacy.config.js.
 *
 * 1. dist/legacy.js (webpack.legacy.config.js) must be ES5: parsed by acorn, ecmaVersion 5.
 * 2. It runs in a vm context where the ES2015+ globals are deleted (Promise, fetch, AbortController, Map, Set,
 *    Symbol, typed arrays, Object.assign, Object.entries, ...), with an XMLHttpRequest of node's http (no onload,
 *    as IE 9's), posting to a stub jserv here; its console prints must match.
 *
 * Not an old engine (V8 still parses ES2015+, hence the parse of 1.), but the bundle can't use what's deleted
 * unless the build brought it.
 */
const fs = require("fs");
const path = require("path");
const http = require("http");
const vm = require("vm");
const acorn = require("acorn");

const bundle = path.resolve(__dirname, "dist", "legacy.js");
const src = fs.readFileSync(bundle, "utf8");

function fail(msg) {
  console.error("[run-legacy] FAILED: " + msg);
  process.exit(1);
}

// 1. ES5 syntax
try {
  acorn.parse(src, { ecmaVersion: 5 });
  console.log("[run-legacy] ES5 syntax: ok, " + src.length + " bytes");
} catch (e) {
  const at = e.pos === undefined ? "" : ": ..." + src.slice(Math.max(0, e.pos - 40), e.pos + 40) + "...";
  fail("not ES5, " + e.message + at);
}

// 2. a stub jserv: echo.less answers the request's a as the message
const server = http.createServer(function (req, res) {
  let body = "";
  req.on("data", function (c) { body += c; });
  req.on("end", function () {
    let a;
    try { a = JSON.parse(body).body[0].a; } catch (e) { a = "unparsed request"; }
    const ok = req.url === "/echo.less";
    res.writeHead(200, { "Content-Type": "application/json;charset=utf-8" });
    res.end(JSON.stringify({
      type: "io.odysz.semantic.jprotocol.AnsonMsg",
      code: ok ? "ok" : "exSemantic",
      port: "echo",
      body: [{ type: "io.odysz.semantic.jprotocol.AnsonResp", m: ok ? a : "no port " + req.url }],
    }));
  });
});

/** XMLHttpRequest of node's http: open, setRequestHeader, send, abort, onreadystatechange only (IE 9 has no onload) */
function NodeXhr() {
  this.readyState = 0;
  this.status = 0;
  this.statusText = "";
  this.responseText = "";
  this.onreadystatechange = null;
  this._headers = {};
}
NodeXhr.prototype.open = function (method, url) { this._method = method; this._url = url; this.readyState = 1; };
NodeXhr.prototype.setRequestHeader = function (k, v) { this._headers[k] = v; };
NodeXhr.prototype.abort = function () { if (this._req) this._req.destroy(); };
NodeXhr.prototype.send = function (body) {
  const xhr = this;
  const done = function () { xhr.readyState = 4; if (xhr.onreadystatechange) xhr.onreadystatechange(); };
  xhr._req = http.request(xhr._url, { method: xhr._method, headers: xhr._headers }, function (res) {
    let text = "";
    res.setEncoding("utf8");
    res.on("data", function (c) { text += c; });
    res.on("end", function () {
      xhr.status = res.statusCode;
      xhr.statusText = res.statusMessage;
      xhr.responseText = text;
      done();
    });
  });
  xhr._req.on("error", function () { xhr.status = 0; done(); });
  xhr._req.end(body === null || body === undefined ? undefined : body);
};

/** deleted in the context before the bundle runs */
const STRIP = [
  "Promise", "fetch", "AbortController", "Map", "Set", "WeakMap", "WeakSet", "Symbol", "Proxy", "Reflect",
  "ArrayBuffer", "SharedArrayBuffer", "DataView", "Int8Array", "Uint8Array", "Uint8ClampedArray", "Int16Array",
  "Uint16Array", "Int32Array", "Uint32Array", "Float32Array", "Float64Array", "BigInt64Array", "BigUint64Array",
  "TextEncoder", "TextDecoder", "queueMicrotask", "structuredClone",
];
const STRIP_STATICS = {
  Object: ["assign", "entries", "values", "fromEntries", "is", "getOwnPropertySymbols"],
  Array: ["from", "of"],
  Number: ["isNaN", "isFinite", "isInteger"],
};
const STRIP_PROTOS = {
  Array: ["includes", "find", "findIndex", "fill", "flat", "flatMap", "entries", "keys", "values"],
  String: ["includes", "startsWith", "endsWith", "repeat", "padStart", "padEnd", "trimStart", "trimEnd"],
};

function stripScript() {
  const lines = STRIP.map(function (n) { return "delete this." + n + ";"; });
  Object.keys(STRIP_STATICS).forEach(function (o) {
    STRIP_STATICS[o].forEach(function (m) { lines.push("delete " + o + "." + m + ";"); });
  });
  Object.keys(STRIP_PROTOS).forEach(function (o) {
    STRIP_PROTOS[o].forEach(function (m) { lines.push("delete " + o + ".prototype." + m + ";"); });
  });
  // what's left, printed as the first line
  lines.push("console.log('[strip] ' + [typeof Promise, typeof fetch, typeof Map, typeof Symbol, typeof Uint8Array,"
    + " typeof Object.assign, typeof Object.entries, typeof [].includes].join(','));");
  return lines.join("\n");
}

server.listen(0, "127.0.0.1", function () {
  const out = [];
  const record = function () { out.push(Array.prototype.slice.call(arguments).join(" ")); };
  const sandbox = {
    console: { log: record, info: record, debug: function () {}, warn: function () {}, error: record },
    setTimeout: setTimeout,
    clearTimeout: clearTimeout,
    XMLHttpRequest: NodeXhr,
    navigator: { userAgent: "run-legacy" },
    __jserv__: "http://127.0.0.1:" + server.address().port,
  };
  sandbox.window = sandbox;
  sandbox.self = sandbox;
  const ctx = vm.createContext(sandbox);

  try {
    vm.runInContext(stripScript(), ctx);
    vm.runInContext(src, ctx, { filename: "legacy.js" });
  } catch (e) {
    server.close();
    fail("the bundle threw " + (e && e.name ? e.name + ": " + e.message : String(e)));
  }

  const expected = [
    "[strip] undefined,undefined,undefined,undefined,undefined,undefined,undefined,undefined",
    "[legacy] ok ok echo",
  ];
  const started = Date.now();
  (function check() {
    const got = out.filter(function (l) { return /^\[(strip|legacy)\]/.test(l); });
    if (got.length >= expected.length || Date.now() - started > 5000) {
      server.close();
      got.forEach(function (l) { console.log("  " + l); });
      if (JSON.stringify(got) !== JSON.stringify(expected))
        fail("expected\n  " + expected.join("\n  ") + "\nall printed:\n  " + out.join("\n  "));
      console.log("[run-legacy] ok");
    } else setTimeout(check, 50);
  })();
});
