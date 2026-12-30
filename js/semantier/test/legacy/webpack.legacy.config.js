/**
 * An example of building semantier for legacy browsers (IE 9, iOS 6): npm run test:legacy.
 *
 * - @babel/preset-env (ie 9, ios 6, forceAllTransforms) rewrites the syntax to ES5;
 * - babel-plugin-polyfill-corejs3 (usage-global) imports core-js' modules where the code uses them,
 *   e.g. Promise, Object.assign, Object.entries, Symbol, Map, Set: preset-env doesn't;
 * - semantier's legacy.ts: fetch and AbortController, which core-js hasn't, imported first (legacy-entry.ts).
 *
 * semantier is published as TypeScript sources: a page for legacy browsers compiles it with the same
 * rule (exclude node_modules but @anclient/semantier), e.g. semantic-doc/update-portal/webpack.config.js.
 * core-js and the plugin are the page's dependencies, not semantier's (here: devDependencies).
 */
const path = require("path");

const targets = { ie: "9", ios: "6" };

module.exports = {
  mode: "production",
  entry: path.resolve(__dirname, "legacy-entry.ts"),
  output: {
    filename: "legacy.js",
    path: path.resolve(__dirname, "dist"),
  },
  target: ["web", "es5"],
  resolve: {
    extensions: [".ts", ".js"],
  },
  module: {
    rules: [
      {
        test: /\.[jt]s$/,
        exclude: /node_modules[\\/](?!@anclient[\\/]semantier[\\/])/,
        use: {
          loader: "babel-loader",
          options: {
            babelrc: false,
            configFile: false,
            presets: [
              ["@babel/preset-env", { targets, forceAllTransforms: true, modules: false }],
              "@babel/preset-typescript",
            ],
            plugins: [["polyfill-corejs3", { method: "usage-global", targets }]],
          },
        },
      },
    ],
  },
  optimization: { minimize: true },
};
