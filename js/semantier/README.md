[![Ukraine](https://cdn3.emoji.gg/emojis/6101-ukraine.gif)](https://emoji.gg/emoji/6101-ukraine)
[![npm](https://img.shields.io/npm/v/@anclient/semantier?logo=npm)](https://npmjs.org/package/@anclient/semantier)

# About @anclient/semantier

 @client/semantier is a sub-module of Anclient, implementing the Typescript version of semantic tier
 for communicating with json data service implemented by Semantic.jserv.
 
# Install

```
    npm install @anclient/semantier
```

# Legacy browsers (IE 9, iOS 6)

semantier is published as TypeScript sources: a page compiles it with its own webpack and Babel. For browsers
without ES2015, the page imports [legacy.ts](legacy.ts) first, `import "@anclient/semantier/legacy"` (fetch and
AbortController, since 1.1.5), and its build adds the rest semantier uses at run time; semantier depends on none
of it. An example, with its test, is [test/legacy](test/legacy):

- [webpack.legacy.config.js](test/legacy/webpack.legacy.config.js): `@babel/preset-env` (targets ie 9, ios 6,
  forceAllTransforms) for the syntax, and `babel-plugin-polyfill-corejs3` (usage-global) importing core-js'
  modules where the code uses them, e.g. Promise, Object.assign, Object.entries, Map, Set, Symbol;
  semantier compiled by the same rule (`exclude` node_modules but `@anclient/semantier`);
- [legacy-entry.ts](test/legacy/legacy-entry.ts): the page, importing `legacy.ts` first (`fetch` and
  `AbortController`, with XMLHttpRequest, which core-js hasn't);
- [run-legacy.js](test/legacy/run-legacy.js), `npm run test:legacy`, in node: the bundle must parse as ES5
  (acorn), and run in a vm context without the ES2015+ globals (Promise, fetch, Map, Symbol, typed arrays,
  Object.assign, ...), posting to a stub jserv; the console prints are matched.

core-js and the plugin are the page's dependencies (here, devDependencies). A page built this way:
semantic-doc's update-portal. Not for @anclient/anreact: React 18+ doesn't support these browsers.

# Releases

- Since 1.0.4, AES package are upgraded, and no longer suppor semantic.transact 1.5.76 or early, which is 
  using io.odysz.common.AESHelper2 since 1.5.77. 