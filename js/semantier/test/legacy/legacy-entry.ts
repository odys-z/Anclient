/**
 * The legacy example's page script: semantier posting a request on an ES5 engine without Promise, fetch,
 * Map, Symbol, Object.assign ... (run-legacy.js). Built by webpack.legacy.config.js.
 * Prints "[legacy] ok <code> <msg>" or "[legacy] error ...", matched by run-legacy.js.
 */
// first: fetch and AbortController, before semantier is used (a page: import "@anclient/semantier/legacy")
import "../../legacy";
import { AnsonBody, AnsonMsg, AnsonResp, Inseclient, Protocol } from "../../anclient";

var jserv = (window as any).__jserv__ as string;
var client = new Inseclient({ urlRoot: jserv });

var req = client.userReq("/legacy", Protocol.Port.echo, new AnsonBody({ type: "io.odysz.semantic.jprotocol.AnsonBody", a: "echo" }));
client.commit(
  req,
  function (resp: AnsonMsg<AnsonResp>) {
    console.log("[legacy] ok " + resp.code + " " + resp.Body()!.msg());
  },
  {
    onError: function (code: string, resp: AnsonMsg<AnsonResp>) {
      console.log("[legacy] error " + code + " " + (resp && resp.Body ? resp.Body()!.msg() : ""));
    },
  }
);
