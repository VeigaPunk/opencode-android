// Compiles OpenCode into one Android executable, with a PTY backend that needs no native library.
// Mirrors packages/opencode/script/build.ts. Run from packages/opencode: build.ts <arch> <outfile>
import path from "path"
import { createSolidTransformPlugin } from "@opentui/solid/bun-plugin"

const [arch, outfile] = process.argv.slice(2)
const version = process.env.OPENCODE_VERSION!
const models = await Bun.file(process.env.MODELS_DEV_API_JSON!).text()
const core = path.resolve("../core/src")
const ui = path.resolve("../app/dist")

const files = (await Array.fromAsync(new Bun.Glob("**/*").scan({ cwd: ui }))).filter((f) => !f.endsWith(".map")).sort()
const webUI = [
  ...files.map((f, i) => `import f${i} from ${JSON.stringify("../app/dist/" + f)} with { type: "file" };`),
  "export default {",
  ...files.map((f, i) => `${JSON.stringify(f)}: f${i},`),
  "}",
].join("\n")
const treeSitter = "opentui-tree-sitter-worker.js"
const worker = "./src/cli/tui/worker.ts"

const result = await Bun.build({
  conditions: ["bun", "node"],
  tsconfig: "./tsconfig.json",
  plugins: [
    createSolidTransformPlugin(),
    {
      name: "android-pty",
      setup: (b) => void b.onResolve({ filter: /^#pty$/ }, () => ({ path: path.join(core, "pty/pty.android.ts") })),
    },
  ],
  external: ["node-gyp"],
  format: "esm",
  minify: true,
  splitting: true,
  compile: {
    autoloadBunfig: false,
    autoloadDotenv: false,
    autoloadTsconfig: true,
    autoloadPackageJson: true,
    target: `bun-linux-${arch}-android` as any,
    outfile,
    execArgv: [`--user-agent=opencode/${version}`, "--use-system-ca", "--"],
  },
  files: {
    [treeSitter]: await Bun.file(Bun.fileURLToPath(import.meta.resolve("@opentui/core/parser.worker"))).text(),
    "opencode-web-ui.gen.ts": webUI,
  },
  entrypoints: ["./src/index.ts", worker, treeSitter, "opencode-web-ui.gen.ts"],
  define: {
    FFF_LIBC: '"gnu"',
    OPENCODE_VERSION: `'${version}'`,
    OPENCODE_MODELS_DEV: models,
    OTUI_TREE_SITTER_WORKER_PATH: "/$bunfs/root/" + treeSitter,
    OPENCODE_WORKER_PATH: worker,
    OPENCODE_CHANNEL: "'latest'",
    OPENCODE_LIBC: "'glibc'",
    "process.env.OPENTUI_LIBC": '"glibc"',
  },
})
for (const log of result.logs) console.log(log)
