"""Tests for dir_guard.py. Run: python3 -I .claude/hooks/test_dir_guard.py"""
import datetime
import importlib.util
import os
import subprocess
import tempfile
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
spec = importlib.util.spec_from_file_location("dir_guard", os.path.join(HERE, "dir_guard.py"))
dg = importlib.util.module_from_spec(spec)
spec.loader.exec_module(dg)

HOME = os.path.expanduser("~")


def git(cwd, *args):
    subprocess.run(["git", "-C", cwd, *args], check=True, capture_output=True,
                   env={**os.environ, "GIT_AUTHOR_NAME": "t", "GIT_AUTHOR_EMAIL": "t@t",
                        "GIT_COMMITTER_NAME": "t", "GIT_COMMITTER_EMAIL": "t@t"})


class DirGuardTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.tmp = tempfile.TemporaryDirectory()
        base = os.path.realpath(cls.tmp.name)
        cls.main = os.path.join(base, "proj")
        cls.sibling = os.path.join(base, "proj-wt")
        cls.other = os.path.join(base, "elsewhere")
        os.makedirs(cls.main)
        os.makedirs(cls.other)
        git(cls.main, "init", "-q", "-b", "main")
        with open(os.path.join(cls.main, "a.txt"), "w") as f:
            f.write("a")
        git(cls.main, "add", "a.txt")
        git(cls.main, "commit", "-q", "-m", "init")
        git(cls.main, "worktree", "add", "-q", cls.sibling, "-b", "wt")

    @classmethod
    def tearDownClass(cls):
        cls.tmp.cleanup()

    def check(self, tool, cwd=None, **inp):
        return dg.check_tool({"tool_name": tool, "tool_input": inp, "cwd": cwd or self.main})

    # --- file tools
    def test_read_inside_current_worktree(self):
        self.assertIsNone(self.check("Read", file_path=os.path.join(self.main, "a.txt")))

    def test_read_sibling_worktree_allowed(self):
        self.assertIsNone(self.check("Read", file_path=os.path.join(self.sibling, "a.txt")))

    def test_write_sibling_worktree_denied(self):
        self.assertIn("read-only", self.check("Write", file_path=os.path.join(self.sibling, "x.txt")))

    def test_write_current_worktree_allowed(self):
        self.assertIsNone(self.check("Edit", file_path=os.path.join(self.main, "a.txt")))

    def test_read_and_write_elsewhere_denied(self):
        p = os.path.join(self.other, "f.txt")
        self.assertIsNotNone(self.check("Read", file_path=p))
        self.assertIsNotNone(self.check("Write", file_path=p))

    def test_grep_and_glob_default_to_cwd_and_check_path(self):
        self.assertIsNone(self.check("Grep", pattern="x"))
        self.assertIsNotNone(self.check("Grep", pattern="x", path=self.other))
        self.assertIsNotNone(self.check("Glob", pattern=self.other + "/**/*.md"))

    def test_symlink_escape_denied(self):
        link = os.path.join(self.main, "escape")
        if not os.path.lexists(link):
            os.symlink(self.other, link)
        self.assertIsNotNone(self.check("Read", file_path=os.path.join(link, "f.txt")))

    def test_claude_home_allowed_but_secrets_denied(self):
        self.assertIsNone(self.check("Read", file_path=os.path.join(HOME, ".claude", "CLAUDE.md")))
        self.assertIsNone(self.check("Write", file_path=os.path.join(HOME, ".claude", "plans", "p.md")))
        self.assertIsNotNone(self.check("Read", file_path=os.path.join(HOME, ".claude", "rv-prod-ses-sender-key.env")))
        self.assertIsNotNone(self.check("Read", file_path=os.path.join(self.main, ".env")))
        self.assertIsNotNone(self.check("Read", file_path=os.path.join(self.main, "creds", "server.pem")))

    def test_scratchpad_allowed(self):
        wt = dg.current_worktree(self.main)
        scratch = dg.scratch_root(wt)
        self.assertIsNone(self.check("Write", file_path=os.path.join(scratch, "sess", "x.py")))

    def test_guard_files_protected_from_agent_writes(self):
        self.assertIn("only be changed by the user",
                      self.check("Edit", file_path=os.path.join(self.main, ".claude", "dir-guard.allow")))
        self.assertIn("only be changed by the user",
                      self.check("Write", file_path=os.path.join(self.main, ".claude", "hooks", "dir_guard.py")))

    # --- grants
    def test_user_grant_allows_until_expiry(self):
        os.makedirs(os.path.join(self.main, ".claude"), exist_ok=True)
        allow = os.path.join(self.main, ".claude", "dir-guard.allow")
        future = (datetime.date.today() + datetime.timedelta(days=1)).isoformat()
        past = (datetime.date.today() - datetime.timedelta(days=1)).isoformat()
        target = os.path.join(self.other, "f.txt")
        try:
            with open(allow, "w") as f:
                f.write(f"{self.other} # until {future}\n")
            self.assertIsNone(self.check("Read", file_path=target))
            with open(allow, "w") as f:
                f.write(f"{self.other} # until {past}\n")
            self.assertIsNotNone(self.check("Read", file_path=target))
        finally:
            os.remove(allow)

    # --- Bash
    def bash(self, command):
        return self.check("Bash", command=command)

    def test_bash_inside_paths_allowed(self):
        self.assertIsNone(self.bash(f"cat {self.main}/a.txt && git status"))
        self.assertIsNone(self.bash("python3 -I scripts/x.py --dry-run"))

    def test_bash_outside_absolute_path_denied(self):
        self.assertIsNotNone(self.bash(f"cat {self.other}/f.txt"))
        self.assertIsNotNone(self.bash("cat /etc/passwd"))
        self.assertIsNotNone(self.bash(f"git -C {self.other} status"))

    def test_bash_home_and_dotdot_denied(self):
        self.assertIsNotNone(self.bash("ls ~/Documents"))
        self.assertIsNotNone(self.bash("cat ../elsewhere/f.txt"))
        self.assertIsNotNone(self.bash(f"cat {self.main}/../elsewhere/f.txt"))

    def test_bash_redirect_and_write_verbs_into_sibling_denied(self):
        self.assertIsNotNone(self.bash(f"echo hi > {self.sibling}/x.txt"))
        self.assertIsNotNone(self.bash(f"mv a.txt {self.sibling}/a.txt"))
        self.assertIsNone(self.bash(f"cat {self.sibling}/a.txt"))

    def test_bash_text_with_slashes_and_heredocs_not_flagged(self):
        self.assertIsNone(self.bash('git commit -m "route /api/v1/* and /nonexistent/x"'))
        self.assertIsNone(self.bash("git commit -m \"$(cat <<'EOF'\nsee /etc/passwd and /Users/x/y\nEOF\n)\""))
        self.assertIsNone(self.bash("grep -rn '/api/v1' docs"))

    def test_bash_system_exec_allowed(self):
        self.assertIsNone(self.bash("/usr/bin/env python3 -I x.py"))
        self.assertIsNone(self.bash("ls > /dev/null"))

    def test_main_fails_closed_on_garbage(self):
        import io
        import sys
        old = sys.stdin
        sys.stdin = io.StringIO("not json")
        try:
            self.assertEqual(dg.main(), 2)
        finally:
            sys.stdin = old


if __name__ == "__main__":
    unittest.main(verbosity=1)
