/**
 * For legacy browsers: import "@anclient/semantier/legacy" first, before semantier is used.
 *
 * fetch and AbortController for browsers without them (IE 9, iOS 6): only what @anclient/semantier's
 * AnClient.post() uses - fetch(url, {method, headers, body, signal}) answering {ok, status, statusText, text()},
 * and an AbortController whose abort() aborts the request. With XMLHttpRequest and onreadystatechange
 * (IE 9's XHR has no onload). No dependencies: Promise, Object.assign etc. are core-js', added by the page's
 * build (babel-plugin-polyfill-corejs3) for the same targets, see test/legacy/webpack.legacy.config.js.
 * @since 1.1.5
 */
var w = window as any;

if (typeof w.AbortController === "undefined") {
  w.AbortController = function (this: any) {
    var signal = { aborted: false, onabort: null as null | (() => void) };
    this.signal = signal;
    this.abort = function () {
      if (!signal.aborted) {
        signal.aborted = true;
        if (signal.onabort) {
          signal.onabort();
        }
      }
    };
  };
}

if (typeof w.fetch === "undefined") {
  w.fetch = function (url: string, init?: any) {
    var opts = init || {};
    return new Promise(function (resolve, reject) {
      var xhr = new XMLHttpRequest();
      var done = false;
      xhr.open(opts.method || "GET", url, true);

      var headers = opts.headers || {};
      for (var k in headers) {
        if (Object.prototype.hasOwnProperty.call(headers, k)) {
          xhr.setRequestHeader(k, headers[k]);
        }
      }

      var signal = opts.signal;
      if (signal) {
        if (signal.aborted) {
          reject(new Error("Aborted"));
          return;
        }
        signal.onabort = function () {
          done = true;
          xhr.abort();
          reject(new Error("Aborted"));
        };
      }

      xhr.onreadystatechange = function () {
        if (xhr.readyState !== 4 || done) {
          return;
        }
        done = true;
        if (xhr.status === 0) {
          reject(new Error("Network failed"));
          return;
        }
        var text = xhr.responseText;
        resolve({
          ok: xhr.status >= 200 && xhr.status < 300,
          status: xhr.status,
          statusText: xhr.statusText,
          text: function () {
            return Promise.resolve(text);
          },
        });
      };

      xhr.send(opts.body === undefined || opts.body === null ? null : opts.body);
    });
  };
}

export {};
