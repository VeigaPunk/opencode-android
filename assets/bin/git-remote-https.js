// Git's HTTPS transport on OpenCode's own runtime, so the app carries no curl and no second TLS library.
// Fetch uses protocol v2 (stateless-connect); push drives `git send-pack --stateless-rpc`.
const url = new URL(process.argv[3] ?? process.argv[2])
const git = (args, options) => Bun.spawn(["git", ...args], { stderr: "inherit", ...options })
const die = (message) => {
  console.error(`fatal: ${message}`)
  process.exit(128)
}

let login = url.username || url.password ? { username: decodeURIComponent(url.username), password: decodeURIComponent(url.password) } : null
url.username = url.password = ""
const base = url.href.replace(/\/$/, "")

async function credential(action, fields = {}) {
  const lines = Object.entries({ protocol: url.protocol.slice(0, -1), host: url.host, path: url.pathname.slice(1), ...fields })
  const input = lines.map(([k, v]) => `${k}=${v}\n`).join("") + "\n"
  const proc = git(["credential", action], { stdin: new Blob([input]), stdout: "pipe" })
  const text = await new Response(proc.stdout).text()
  if ((await proc.exited) !== 0) die(`no credentials for ${url.host}`)
  return Object.fromEntries(text.split("\n").filter(Boolean).map((l) => [l.slice(0, l.indexOf("=")), l.slice(l.indexOf("=") + 1)]))
}

async function request(path, init = {}) {
  const send = () =>
    fetch(base + path, {
      ...init,
      headers: {
        "User-Agent": "git/opencode-android",
        ...init.headers,
        ...(login && { Authorization: "Basic " + Buffer.from(`${login.username}:${login.password}`).toString("base64") }),
      },
    })
  let response = await send()
  if (response.status === 401 && !init.body) {
    login = await credential("fill", login ? { username: login.username } : {})
    response = await send()
    await credential(response.status === 401 ? "reject" : "approve", login)
  }
  if (!response.ok) die(`${base}: HTTP ${response.status} ${response.statusText}`)
  return response
}

// A buffered reader over git's packet-line framing.
function reader(stream) {
  const source = stream.getReader()
  let buffer = Buffer.alloc(0)
  const need = async (n) => {
    while (buffer.length < n) {
      const { done, value } = await source.read()
      if (done) return false
      buffer = Buffer.concat([buffer, value])
    }
    return true
  }
  const take = (n) => {
    const out = buffer.subarray(0, n)
    buffer = buffer.subarray(n)
    return out
  }
  return {
    async line() {
      for (let at; ; ) {
        if ((at = buffer.indexOf(10)) >= 0) return take(at + 1).toString().trimEnd()
        if (!(await need(buffer.length + 1))) return null
      }
    },
    // One packet as { head, body }, where body is null for flush and the other special packets.
    async packet() {
      if (!(await need(4))) return null
      const length = parseInt(buffer.subarray(0, 4).toString(), 16)
      if (Number.isNaN(length)) die("malformed packet")
      if (length < 4) return { head: take(4), body: null, flush: length === 0 }
      if (!(await need(length))) die("connection closed early")
      return { head: take(4), body: take(length - 4) }
    },
    async rest() {
      while (await need(buffer.length + 1));
      return take(buffer.length)
    },
  }
}

// Git closes the pipe when it has what it needs; that is the end of the job, not an error.
const write = (data) => Bun.write(Bun.stdout, data).catch(() => process.exit(0))

async function advertisement(service, headers) {
  const response = await request(`/info/refs?service=${service}`, { headers })
  if (!response.headers.get("content-type")?.includes(`x-${service}-advertisement`)) die(`${base} is not a git repository`)
  const body = Buffer.from(await response.arrayBuffer())
  if (body.subarray(4, 14).toString() !== "# service=") return body
  return body.subarray(parseInt(body.subarray(0, 4).toString(), 16) + 4)
}

const post = (service, body, headers) =>
  request(`/${service}`, {
    method: "POST",
    body,
    headers: { "Content-Type": `application/x-${service}-request`, Accept: `application/x-${service}-result`, ...headers },
  })

async function connect(service) {
  const v2 = { "Git-Protocol": "version=2" }
  const refs = await advertisement(service, v2)
  if (!refs.subarray(4, 13).equals(Buffer.from("version 2"))) die(`${url.host} does not support git protocol v2`)
  await write("\n")
  await write(refs)
  for (;;) {
    const parts = []
    for (let packet; ; ) {
      packet = await stdin.packet()
      if (!packet) return
      parts.push(packet.head, packet.body ?? Buffer.alloc(0))
      if (packet.flush) break
    }
    const response = await post(service, Buffer.concat(parts), v2)
    for await (const chunk of response.body) await write(chunk)
    await write("0002")
  }
}

let remoteRefs
async function list() {
  remoteRefs = await advertisement("git-receive-pack")
  const packets = reader(new Blob([remoteRefs]).stream())
  let out = ""
  for (let packet; (packet = await packets.packet())?.body; ) {
    const [hash, name] = packet.body.toString().split("\0")[0].trim().split(" ")
    if (name && name !== "capabilities^{}" && !name.startsWith(".have")) out += `${hash} ${name}\n`
  }
  await write(out + "\n")
}

const flags = new Set()
async function push(specs) {
  const service = "git-receive-pack"
  const framed = specs.map((s) => (Buffer.byteLength(s) + 4).toString(16).padStart(4, "0") + s).join("") + "0000"
  const proc = git(["send-pack", "--stateless-rpc", "--helper-status", "--thin", ...flags, "--stdin", base], {
    stdin: "pipe",
    stdout: "pipe",
  })
  proc.stdin.write(framed)
  proc.stdin.write(remoteRefs)
  await proc.stdin.flush()
  const out = reader(proc.stdout)
  for (let packet; (packet = await out.packet())?.body; ) {
    const parts = []
    for (; packet?.body; packet = await out.packet()) parts.push(packet.body)
    const response = await post(service, Buffer.concat(parts))
    proc.stdin.write(new Uint8Array(await response.arrayBuffer()))
    await proc.stdin.flush()
  }
  proc.stdin.end()
  await write(Buffer.concat([await out.rest(), Buffer.from("\n")]))
  await proc.exited
}

const stdin = reader(Bun.stdin.stream())
for (let line; (line = await stdin.line()) !== null; ) {
  const [command, ...args] = line.split(" ")
  if (line === "") break
  if (command === "capabilities") await write("stateless-connect\npush\noption\n\n")
  else if (command === "option") {
    const [name, value] = args
    const flag = { "dry-run": "--dry-run", atomic: "--atomic" }[name]
    if (flag && value === "true") flags.add(flag)
    await write(flag || ["progress", "verbosity"].includes(name) ? "ok\n" : "unsupported\n")
  } else if (command === "stateless-connect") {
    await connect(args[0])
    break
  } else if (command === "list") await list()
  else if (command === "push") {
    const specs = [line.slice(5)]
    while ((line = await stdin.line())) specs.push(line.slice(5))
    await push(specs)
  } else die(`unsupported command: ${command}`)
}
