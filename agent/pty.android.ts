// Upstream uses bun-pty, a native library with no Android build. Bun has a PTY built in.
import type { Disp, Exit, Opts, Proc } from "./pty"

export type { Disp, Exit, Opts, Proc } from "./pty"

function channel<T>() {
  const listeners = new Set<(value: T) => void>()
  const early: T[] = []
  return {
    emit(value: T) {
      if (listeners.size === 0) early.push(value)
      for (const listener of listeners) listener(value)
    },
    on(listener: (value: T) => void): Disp {
      listeners.add(listener)
      for (const value of early.splice(0)) listener(value)
      return { dispose: () => void listeners.delete(listener) }
    },
  }
}

export function spawn(file: string, args: string[], opts: Opts): Proc {
  const data = channel<string>()
  const exit = channel<Exit>()
  const decoder = new TextDecoder()
  const proc = Bun.spawn([file, ...args], {
    cwd: opts.cwd,
    env: { ...opts.env, TERM: opts.name },
    terminal: {
      cols: opts.cols ?? 80,
      rows: opts.rows ?? 24,
      data: (_, bytes) => data.emit(decoder.decode(bytes, { stream: true })),
    },
  })
  const terminal = proc.terminal!
  void proc.exited.then((exitCode) => {
    exit.emit({ exitCode, signal: proc.signalCode ?? undefined })
    terminal.close()
  })
  return {
    pid: proc.pid,
    onData: data.on,
    onExit: exit.on,
    write: (text) => void terminal.write(text),
    resize: (cols, rows) => terminal.resize(cols, rows),
    kill: (signal) => proc.kill((signal ?? "SIGHUP") as NodeJS.Signals),
  }
}
