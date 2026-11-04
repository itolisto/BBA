#!/usr/bin/env python3
"""dir-guard: PreToolUse hook that keeps file access inside the project.

Policy (same as the global rule in ~/.claude/CLAUDE.md and BIA One's AGENTS.md):

  Reads   allowed in: the current worktree, every other worktree of this repo,
          and the allowed-external roots below.
  Writes  allowed in: the current worktree and the allowed-external roots.
          Other worktrees are read-only.
  Anything else is denied, fail-closed.

Allowed-external roots: ~/.claude (memory, plans, skills), this session's
scratchpad under /private/tmp/claude-<uid>/<project slug>/, and ~/.Trash
(writes only, recoverable deletes). Secrets are never readable, wherever they sit.

Escape hatch: the USER adds an absolute path to .claude/dir-guard.allow (one per
line, optional "# until YYYY-MM-DD"). The guard refuses writes to that file and
to this script, so an agent cannot grant itself access.

Shell commands are only partially enforced: absolute, ~ and ../ paths in a
command line are checked; reads done inside an interpreter or script are not
visible. Treat the shell as an honour system. This is a guardrail, not a
security boundary.

Exit code 2 (with a message on stderr) blocks the tool call. Any internal error
also blocks (fail-closed).
"""
import datetime
import fnmatch
import json
import os
import re
import shlex
import subprocess
import sys

HOME = os.path.realpath(os.path.expanduser("~"))
READ_TOOLS = {"Read", "Glob", "Grep"}
WRITE_TOOLS = {"Write", "Edit", "NotebookEdit"}
PATH_KEYS = ("file_path", "path", "notebook_path")
SYSTEM_EXEC_PREFIXES = ("/usr/bin", "/bin", "/usr/sbin", "/sbin", "/usr/local/bin",
                        "/opt/homebrew/bin", "/usr/libexec", "/dev/null", "/dev/stdout", "/dev/stderr")
SAFE_DEVICES = ("/dev/null", "/dev/stdout", "/dev/stderr", "/dev/tty")
WRITE_VERBS = {"rm", "rmdir", "mv", "cp", "touch", "mkdir", "tee", "chmod", "chown", "ln",
               "truncate", "install", "dd", "unlink"}
SECRET_NAME_PATTERNS = (".env", ".env.*", "*.env", "*.pem", "*.key", "credenciales*", "*secret*", "id_rsa*", "id_ed25519*")
SECRET_DIRS_UNDER_CLAUDE = ("prod-queries", "prod-schema-check", "security", "release-logs", "daemon-auth-cooldown")


def real(path):
    return os.path.realpath(os.path.expanduser(path))


def inside(path, root):
    return path == root or path.startswith(root.rstrip("/") + "/")


def run_git(args, cwd):
    out = subprocess.run(["git", "-C", cwd, *args], capture_output=True, text=True, timeout=10)
    return out.stdout if out.returncode == 0 else ""


def current_worktree(cwd):
    top = run_git(["rev-parse", "--show-toplevel"], cwd).strip()
    return real(top or cwd)


def all_worktrees(cwd):
    roots = []
    for line in run_git(["worktree", "list", "--porcelain"], cwd).splitlines():
        if line.startswith("worktree "):
            roots.append(real(line[len("worktree "):]))
    return roots


def scratch_root(worktree):
    slug = worktree.replace("/", "-")
    return real(f"/private/tmp/claude-{os.getuid()}/{slug}")


def user_grants(worktree):
    """Paths the user allowed in .claude/dir-guard.allow (not expired)."""
    grants = []
    try:
        with open(os.path.join(worktree, ".claude", "dir-guard.allow"), encoding="utf-8") as f:
            for line in f:
                line = line.strip()
                if not line or line.startswith("#"):
                    continue
                path, _, comment = line.partition("#")
                m = re.search(r"until\s+(\d{4}-\d{2}-\d{2})", comment)
                if m and datetime.date.fromisoformat(m.group(1)) < datetime.date.today():
                    continue
                grants.append(real(path.strip()))
    except FileNotFoundError:
        pass
    return grants


def is_secret(path):
    base = os.path.basename(path)
    if any(fnmatch.fnmatch(base, p) for p in SECRET_NAME_PATTERNS):
        return True
    claude_home = os.path.join(HOME, ".claude")
    if inside(path, claude_home):
        rel = os.path.relpath(path, claude_home).split(os.sep)
        if rel[0] in SECRET_DIRS_UNDER_CLAUDE or rel[0].startswith("rv-"):
            return True
    return False


def decide(path, write, ctx):
    """Return None if allowed, else a reason string."""
    p = real(path)
    if is_secret(p):
        return f"{path}: secrets are never readable or writable by the agent"
    protected = [os.path.join(ctx["worktree"], ".claude", "dir-guard.allow"),
                 os.path.join(ctx["worktree"], ".claude", "hooks", "dir_guard.py")]
    if write and p in [real(x) for x in protected]:
        return f"{path}: the guard and its allow-list can only be changed by the user"
    if write:
        roots = [ctx["worktree"], ctx["claude_home"], ctx["scratch"], ctx["trash"]] + ctx["grants"]
    else:
        roots = ctx["worktrees"] + [ctx["claude_home"], ctx["scratch"]] + ctx["grants"]
    if any(inside(p, r) for r in roots):
        return None
    if write and any(inside(p, w) for w in ctx["worktrees"]):
        return f"{path}: another worktree is read-only; write only in the current worktree"
    kind = "write" if write else "read"
    return (f"{path}: {kind} outside the current worktree, its sibling worktrees and the allowed roots "
            f"(~/.claude, session scratchpad). Ask the user to add it to .claude/dir-guard.allow")


def build_ctx(cwd):
    wt = current_worktree(cwd)
    return {
        "cwd": real(cwd),
        "worktree": wt,
        "worktrees": sorted(set(all_worktrees(cwd) + [wt])),
        "claude_home": os.path.join(HOME, ".claude"),
        "trash": os.path.join(HOME, ".Trash"),
        "scratch": scratch_root(wt),
        "grants": user_grants(wt),
    }


def strip_heredocs(command):
    return re.sub(r"<<-?\s*['\"]?(\w+)['\"]?[^\n]*\n.*?\n\s*\1\b", "", command, flags=re.S)


def top_level_exists(token):
    if not token.startswith("/"):
        return True
    first = token.split("/")[1] if len(token.split("/")) > 1 else ""
    return first == "" or os.path.exists("/" + first)


def bash_paths(command, cwd):
    """Yield (path, is_write) candidates found in a shell command."""
    try:
        tokens = shlex.split(strip_heredocs(command), comments=False, posix=True)
    except ValueError:
        tokens = strip_heredocs(command).split()
    verb = None
    prev = ""
    for tok in tokens:
        if tok in ("&&", "||", ";", "|"):
            verb, prev = None, tok
            continue
        if verb is None and not tok.startswith("-") and "=" not in tok.split("/")[0]:
            verb = os.path.basename(tok)
        cand = tok
        write = verb in WRITE_VERBS or prev in (">", ">>")
        m = re.match(r"^(\d?>>?|<)(.+)$", tok)
        if m:
            cand, write = m.group(2), m.group(1).endswith(">") or m.group(1).endswith(">>")
        if "=" in cand and not cand.startswith(("/", "~", ".")):
            cand = cand.split("=", 1)[1]
        if cand.startswith(("/", "~")) or ".." in cand.split("/"):
            if not cand.startswith("/") or top_level_exists(cand):
                full = cand if cand.startswith(("/", "~")) else os.path.join(cwd, cand)
                yield full, write
        prev = tok


def check_tool(data):
    name = data.get("tool_name", "")
    inp = data.get("tool_input", {}) or {}
    cwd = data.get("cwd") or os.getcwd()
    ctx = build_ctx(cwd)

    if name in READ_TOOLS | WRITE_TOOLS:
        write = name in WRITE_TOOLS
        paths = [inp[k] for k in PATH_KEYS if inp.get(k)]
        pat = inp.get("pattern")
        if name == "Glob" and isinstance(pat, str) and pat.startswith(("/", "~")):
            paths.append(pat.split("*")[0].rstrip("/") or "/")
        if not paths and name in ("Glob", "Grep"):
            paths = [cwd]
        for p in paths:
            reason = decide(p if os.path.isabs(os.path.expanduser(p)) else os.path.join(cwd, p), write, ctx)
            if reason:
                return reason
        return None

    if name == "Bash":
        for path, write in bash_paths(inp.get("command", ""), ctx["cwd"]):
            if path in SAFE_DEVICES:
                continue
            if any(path.startswith(pre) for pre in SYSTEM_EXEC_PREFIXES) and not write:
                continue
            reason = decide(path, write, ctx)
            if reason:
                return reason
    return None


def main():
    try:
        data = json.load(sys.stdin)
        reason = check_tool(data)
    except Exception as exc:  # fail closed
        sys.stderr.write(f"dir-guard error (blocking): {exc}\n")
        return 2
    if reason:
        sys.stderr.write(f"dir-guard denied: {reason}\n")
        return 2
    return 0


if __name__ == "__main__":
    sys.exit(main())
