from __future__ import annotations

"""Normalized AI coding agent event interface and adapters.

Supports officially documented lifecycle hooks for:
- Antigravity CLI (`agy` hooks.json camelCase payloads)
- Claude Code (snake_case hooks payloads + PreToolUse envelope)
- OpenAI Codex (`~/.codex/hooks.json` snake_case payloads)

Tool/command classification and session focus rules are adapted from CodePuff 1.1.0
(commit 7fb0dfa), Copyright 2026 Luiz Bizzio, Apache License 2.0.
Privacy guarantee: prompts, commands, file paths, and tool outputs are classified
strictly in memory and NEVER stored or serialized.
"""

from dataclasses import asdict, dataclass
import hashlib
import json
import os
from pathlib import Path
import re
import time
from typing import Any, Dict, List, Optional, Tuple

from .config import CONFIG_DIR
from .pet_state_machine import ActivityEvent

AGENT_EVENTS_FILE = CONFIG_DIR / "agent-events.jsonl"

# ---- Tool & command classification (adapted from CodePuff src/core/classify.js) ---------------

_BY_NAME: Dict[str, Tuple[str, str]] = {}


def _reg(cat: str, act: str, names: Tuple[str, ...]) -> None:
    for name in names:
        _BY_NAME[name] = (cat, act)


_reg("read", "read", (
    "read", "view", "view_file", "read_file", "view_image", "notebookread", "ls",
    "list_dir", "view_file_outline", "view_code_item", "readmcpresource", "listmcpresources",
    "read_resource", "list_resources",
))
_reg("search", "search", (
    "glob", "grep", "grep_search", "find_by_name", "toolsearch", "search", "find",
))
_reg("edit", "edit", (
    "edit", "multiedit", "write", "edit_file", "write_file", "write_to_file",
    "replace_file_content", "multi_replace_file_content", "notebookedit",
    "apply_patch", "str_replace_editor", "create", "str_replace_based_edit_tool",
))
_reg("shell", "run", (
    "bash", "powershell", "shell", "exec_command", "local_shell", "shell_command",
    "run_command", "write_stdin", "bashoutput", "killshell", "monitor", "command_status",
))
_reg("web", "web", (
    "webfetch", "websearch", "web_search", "web_fetch", "search_web", "read_url_content",
))
_reg("agent", "delegate", (
    "task", "agent", "spawn_agent", "subagent", "invoke_subagent", "send_input",
    "send_message", "wait_agent", "swarm", "run_workflow",
))
_reg("plan", "plan", (
    "todowrite", "update_plan", "update_steps", "exitplanmode", "enterplanmode",
    "taskcreate", "taskupdate", "tasklist", "taskget", "taskstop", "taskoutput",
))
_reg("other", "ask", (
    "askuserquestion", "request_user_input", "ask_question", "notify_user",
))

_TEST_PATTERNS = [
    re.compile(r"^(?:npm|pnpm|yarn|bun)\s+(?:run\s+)?(?:test|tests|t|test:[\w:.-]+|check|verify)(?:\s|$)"),
    re.compile(r"^(?:npx|pnpx|bunx)\s+(?:--?\w[\w-]*\s+)*(?:jest|vitest|mocha|ava|tap|playwright\s+test|cypress\s+run|uvu)\b"),
    re.compile(r"^(?:jest|vitest|mocha|ava|tap|uvu|pytest|py\.test|tox|nox|rspec|phpunit|ctest|nosetests|behave)\b"),
    re.compile(r"^(?:playwright\s+test|cypress\s+run)\b"),
    re.compile(r"^go\s+test\b"),
    re.compile(r"^cargo\s+(?:test|nextest)\b"),
    re.compile(r"^dotnet\s+test\b"),
    re.compile(r"^(?:mvn|mvnw|\./mvnw)\s+(?:.*\s)?(?:test|verify)\b"),
    re.compile(r"^(?:gradle|gradlew|\./gradlew)\s+(?:.*\s)?(?:test|testdebugunittest|check)\b"),
    re.compile(r"^swift\s+test\b"),
    re.compile(r"^mix\s+test\b"),
    re.compile(r"^(?:deno|bun)\s+test\b"),
    re.compile(r"^node\s+(?:.*\s)?--test\b"),
    re.compile(r"^(?:python3?|py)\s+(?:-\d\s+)?-m\s+(?:pytest|unittest|nose2|tox)\b"),
    re.compile(r"^(?:make|just|task)\s+(?:test|tests|check)\b"),
]

_SOFT_EXIT_ONE = {"grep", "egrep", "fgrep", "rg", "ag", "ack", "diff", "cmp", "test", "["}
_READ_PROGRAMS = {"cat", "head", "tail", "less", "more", "bat", "nl", "wc", "stat", "file", "ls", "dir", "tree", "pwd", "readlink", "du", "df"}
_SEARCH_PROGRAMS = {"rg", "grep", "egrep", "fgrep", "ag", "ack", "find", "fd", "fdfind", "locate", "which"}
_READ_GIT = {"status", "log", "diff", "show", "blame", "rev-parse", "ls-files", "grep", "describe", "remote", "config", "branch", "tag"}
_TRIVIAL = {"cd", "pushd", "popd", "echo", "export", "true", "false", "sleep", "clear"}
_WRAPPERS = {"sudo", "time", "env", "command", "nohup", "exec", "nice", "timeout", "xargs"}

_DENIED_RE = re.compile(
    r"(?:user|you) (?:doesn't|does not|did not|rejected|denied|declined|refused|chose not)|permission .* denied|was rejected",
    re.IGNORECASE,
)


def _split_segments(text: str) -> Tuple[List[str], bool]:
    segments: List[str] = []
    cur: List[str] = []
    quote = ""
    piped = False
    i = 0
    n = len(text)
    while i < n:
        ch = text[i]
        if quote:
            cur.append(ch)
            if ch == "\\" and quote == '"' and i + 1 < n:
                i += 1
                cur.append(text[i])
            elif ch == quote:
                quote = ""
            i += 1
            continue
        if ch in ('"', "'"):
            quote = ch
            cur.append(ch)
        elif ch in ("\n", ";"):
            seg = "".join(cur).strip()
            if seg:
                segments.append(seg)
            cur = []
        elif ch == "&" and i + 1 < n and text[i + 1] == "&":
            seg = "".join(cur).strip()
            if seg:
                segments.append(seg)
            cur = []
            i += 1
        elif ch == "|" and i + 1 < n and text[i + 1] == "|":
            seg = "".join(cur).strip()
            if seg:
                segments.append(seg)
            cur = []
            i += 1
        elif ch == "|":
            piped = True
            seg = "".join(cur).strip()
            if seg:
                segments.append(seg)
            cur = []
        else:
            cur.append(ch)
        i += 1
    tail = "".join(cur).strip()
    if tail:
        segments.append(tail)
    return segments, piped


def _program_name(word: str) -> str:
    return re.sub(r"^.*[\\/]", "", word).lower()


def _inner_shell_command(prog: str, args: List[str]) -> Optional[str]:
    """Unwrap `bash -lc "..."`, `sh -c "..."`, `zsh -c "..."` so inner test/git commands are classified honestly."""
    if prog in ("bash", "sh", "zsh", "dash", "fish"):
        for idx, arg in enumerate(args):
            if re.match(r"^-[a-z]*c[a-z]*$", arg) and idx + 1 < len(args):
                raw = " ".join(args[idx + 1 :]).strip()
                if len(raw) >= 2 and raw[0] == raw[-1] and raw[0] in ('"', "'"):
                    raw = raw[1:-1]
                return raw
    return None


def analyze_shell_command(command: str, depth: int = 0) -> Dict[str, Any]:
    result: Dict[str, Any] = {"act": "run", "test": False, "commit": False, "piped": False, "soft": False}
    if not command or not command.strip():
        return result
    segments, piped = _split_segments(command[:4000])
    result["piped"] = piped
    act: Optional[str] = None
    last_prog = ""
    for seg in segments:
        parts = seg.split()
        i = 0
        while i < len(parts) and re.match(r"^[A-Za-z_][A-Za-z0-9_]*=", parts[i]):
            i += 1
        while i < len(parts) and _program_name(parts[i]) in _WRAPPERS:
            i += 1
            while i < len(parts) and (parts[i].startswith("-") or "=" in parts[i]):
                i += 1
        if i >= len(parts):
            continue
        prog = _program_name(parts[i])
        args = parts[i + 1 :]
        if depth < 2:
            inner = _inner_shell_command(prog, args)
            if inner is not None:
                found = analyze_shell_command(inner, depth + 1)
                result["test"] = result["test"] or found["test"]
                result["commit"] = result["commit"] or found["commit"]
                result["piped"] = result["piped"] or found["piped"]
                result["soft"] = result["soft"] or found["soft"]
                if act is None and found["act"] != "run":
                    act = found["act"]
                last_prog = ""
                continue
        line = " ".join(parts[i:]).lower()
        last_prog = prog

        if any(p.match(line) for p in _TEST_PATTERNS):
            result["test"] = True
            continue
        if prog == "git":
            sub = ""
            j = 0
            while j < len(args):
                if args[j] in ("-C", "-c", "--git-dir", "--work-tree"):
                    j += 2
                    continue
                if args[j].startswith("-"):
                    j += 1
                    continue
                sub = args[j].lower()
                break
            if sub == "commit" and "--dry-run" not in args:
                result["commit"] = True
            if act is None:
                act = "read" if sub in _READ_GIT else "git"
            continue
        if prog in _TRIVIAL:
            continue
        if prog in _SEARCH_PROGRAMS:
            act = act or "search"
            continue
        if prog in _READ_PROGRAMS:
            act = act or "read"
            continue
        act = act or "run"

    result["soft"] = last_prog in _SOFT_EXIT_ONE
    result["act"] = "test" if result["test"] else ("git" if result["commit"] else (act or "run"))
    return result


def classify_tool(tool_name: Any, tool_input: Any) -> Dict[str, Any]:
    name = str(tool_name or "").strip().lower()
    args = tool_input if isinstance(tool_input, dict) else {}
    if name.startswith("mcp__") or name.startswith("mcp:") or name.startswith("mcp_") or name == "call_mcp_tool":
        return {"cat": "mcp", "act": "mcp", "test": False, "commit": False, "piped": False, "soft": False}
    known = _BY_NAME.get(name)
    if not known:
        return {"cat": "other", "act": "other", "test": False, "commit": False, "piped": False, "soft": False}
    cat, act = known
    if cat == "shell":
        cmd = args.get("command") or args.get("CommandLine") or args.get("cmd") or args.get("script") or args.get("input")
        if isinstance(cmd, list):
            cmd = " ".join(str(x) for x in cmd)
        if isinstance(cmd, str):
            found = analyze_shell_command(cmd)
            return {"cat": "shell", **found}
    return {"cat": cat, "act": act, "test": False, "commit": False, "piped": False, "soft": False}


def extract_exit_code(value: Any, depth: int = 0) -> Tuple[Optional[int], bool, bool]:
    """Return (exit_code, interrupted, is_error) without retaining raw output text."""
    if depth > 3 or value is None:
        return (None, False, False)
    if isinstance(value, str):
        head = value[:600]
        m = re.search(
            r"(?:^|\n)\s*(?:exit(?:ed)?(?:\s+with)?\s+code|process exited with code|exit status|returncode|exit_code)\s*[:=]?\s*(-?\d+)",
            head,
            re.IGNORECASE,
        )
        code = int(m.group(1)) if m else None
        is_err = bool(re.match(r"^\s*(?:error|failed|failure)\b", head, re.IGNORECASE))
        return (code, False, is_err)
    if isinstance(value, dict):
        code = None
        for k in ("exitCode", "exit_code", "returncode", "returnCode", "code", "status"):
            v = value.get(k)
            if isinstance(v, int) and not isinstance(v, bool):
                code = v
                break
        interrupted = bool(value.get("interrupted") or value.get("aborted") or value.get("cancelled"))
        is_err = bool(value.get("isError") or value.get("is_error"))
        if code is None:
            for k in ("metadata", "output", "result", "content", "stdout", "text"):
                if k in value:
                    c2, int2, err2 = extract_exit_code(value[k], depth + 1)
                    if c2 is not None:
                        code = c2
                    interrupted = interrupted or int2
                    is_err = is_err or err2
        return (code, interrupted, is_err)
    return (None, False, False)


def _opaque_session(raw: Any) -> str:
    s = str(raw or "").strip()
    if not s:
        return "default"
    return hashlib.sha256(s.encode("utf-8")).hexdigest()[:12]


# ---- Normalized AgentEvent --------------------------------------------------------------------

@dataclass(frozen=True)
class AgentEvent:
    agent: str  # antigravity | claude | codex
    session_id: str
    event_type: str  # session_start | session_end | prompt | thinking | tool_start | tool_end | permission_request | permission_denied | subagent_start | subagent_stop | turn_end | model_failed
    timestamp_ms: int
    activity: Optional[str] = None
    outcome: Optional[str] = None  # success | failure | interrupted | unknown
    test_verdict: Optional[str] = None  # pass | fail | unknown
    commit: bool = False
    tool_id: Optional[str] = None
    reason: Optional[str] = None

    def to_dict(self) -> Dict[str, Any]:
        return {k: v for k, v in asdict(self).items() if v is not None}

    @classmethod
    def from_dict(cls, data: Dict[str, Any]) -> Optional["AgentEvent"]:
        try:
            agent = str(data.get("agent") or "").strip().lower()
            event_type = str(data.get("event_type") or "").strip().lower()
            if agent not in ("antigravity", "claude", "codex") or not event_type:
                return None
            return cls(
                agent=agent,
                session_id=str(data.get("session_id") or "default")[:24],
                event_type=event_type,
                timestamp_ms=int(data.get("timestamp_ms") or int(time.time() * 1000)),
                activity=data.get("activity"),
                outcome=data.get("outcome"),
                test_verdict=data.get("test_verdict"),
                commit=bool(data.get("commit", False)),
                tool_id=str(data["tool_id"])[:64] if data.get("tool_id") else None,
                reason=str(data["reason"])[:32] if data.get("reason") else None,
            )
        except (TypeError, ValueError):
            return None


# ---- Official Host Adapters -------------------------------------------------------------------

def normalize_antigravity_hook(payload: Dict[str, Any], now_ms: Optional[int] = None) -> Optional[AgentEvent]:
    """Normalize officially documented Antigravity CLI (`agy`) hooks.json camelCase payloads."""
    if not isinstance(payload, dict):
        return None
    ts = int(time.time() * 1000) if now_ms is None else int(now_ms)
    ev_name = str(payload.get("hookEventName") or "").strip()
    sid = _opaque_session(payload.get("conversationId") or payload.get("sessionId"))

    if ev_name == "SessionStart":
        return AgentEvent(agent="antigravity", session_id=sid, event_type="session_start", timestamp_ms=ts)
    if ev_name == "PreInvocation":
        return AgentEvent(agent="antigravity", session_id=sid, event_type="thinking", timestamp_ms=ts)
    if ev_name == "PostInvocation":
        return AgentEvent(agent="antigravity", session_id=sid, event_type="thinking", timestamp_ms=ts, reason="post_invocation")
    if ev_name == "PreToolUse":
        tc = payload.get("toolCall") if isinstance(payload.get("toolCall"), dict) else {}
        info = classify_tool(tc.get("name"), tc.get("args"))
        return AgentEvent(
            agent="antigravity",
            session_id=sid,
            event_type="permission_request" if info["act"] == "ask" else "tool_start",
            timestamp_ms=ts,
            activity=info["act"],
            tool_id=str(tc.get("id") or "")[:64] or None,
        )
    if ev_name == "PostToolUse":
        tc = payload.get("toolCall") if isinstance(payload.get("toolCall"), dict) else {}
        info = classify_tool(tc.get("name"), tc.get("args"))
        err_raw = payload.get("error")
        has_err = isinstance(err_raw, str) and bool(err_raw.strip())
        code, interrupted, _ = extract_exit_code(err_raw) if has_err else (0, False, False)
        if has_err and _DENIED_RE.search(err_raw[:300]):
            outcome = "interrupted"
        elif has_err:
            if code == 1 and info["soft"]:
                outcome = "success"
            else:
                outcome = "failure"
        else:
            outcome = "success"
        verdict = None
        if info["test"]:
            if info["piped"]:
                verdict = "unknown"
            elif outcome == "success":
                verdict = "pass"
            elif outcome == "failure":
                verdict = "fail"
            else:
                verdict = "unknown"
        return AgentEvent(
            agent="antigravity",
            session_id=sid,
            event_type="tool_end",
            timestamp_ms=ts,
            activity=info["act"],
            outcome=outcome,
            test_verdict=verdict,
            commit=bool(info["commit"] and outcome == "success"),
            tool_id=str(tc.get("id") or "")[:64] or None,
        )
    if ev_name == "Stop":
        reason_raw = str(payload.get("terminationReason") or "").upper()
        err_raw = str(payload.get("error") or "").strip()
        if reason_raw == "ERROR" or err_raw:
            reason = "error"
        elif reason_raw == "USER_CANCELED":
            reason = "aborted"
        else:
            reason = "done"
        return AgentEvent(agent="antigravity", session_id=sid, event_type="turn_end", timestamp_ms=ts, reason=reason)
    return None


def _normalize_claude_codex(agent: str, payload: Dict[str, Any], now_ms: Optional[int] = None) -> Optional[AgentEvent]:
    if not isinstance(payload, dict):
        return None
    ts = int(time.time() * 1000) if now_ms is None else int(now_ms)
    ev_name = str(payload.get("hook_event_name") or "").strip()
    if not payload.get("session_id"):
        return None
    sid = _opaque_session(payload.get("session_id"))
    is_sub = isinstance(payload.get("agent_id"), str) and bool(payload["agent_id"])

    if ev_name == "SessionStart":
        return AgentEvent(agent=agent, session_id=sid, event_type="session_start", timestamp_ms=ts)
    if ev_name == "SessionEnd":
        return AgentEvent(agent=agent, session_id=sid, event_type="session_end", timestamp_ms=ts)
    if ev_name == "UserPromptSubmit":
        return None if is_sub else AgentEvent(agent=agent, session_id=sid, event_type="prompt", timestamp_ms=ts)
    if ev_name == "PreModelRequest":
        return None if is_sub else AgentEvent(agent=agent, session_id=sid, event_type="thinking", timestamp_ms=ts)
    if ev_name == "PostModelRequest":
        if is_sub:
            return None
        if payload.get("status") == "failed":
            return AgentEvent(agent=agent, session_id=sid, event_type="model_failed", timestamp_ms=ts)
        return AgentEvent(agent=agent, session_id=sid, event_type="thinking", timestamp_ms=ts, reason="post_model")
    if ev_name == "PermissionRequest":
        return AgentEvent(agent=agent, session_id=sid, event_type="permission_request", timestamp_ms=ts)
    if ev_name == "PermissionDenied":
        return AgentEvent(agent=agent, session_id=sid, event_type="permission_denied", timestamp_ms=ts)
    if ev_name == "SubagentStart":
        return AgentEvent(agent=agent, session_id=sid, event_type="subagent_start", timestamp_ms=ts, activity="delegate")
    if ev_name == "SubagentStop":
        return AgentEvent(agent=agent, session_id=sid, event_type="subagent_stop", timestamp_ms=ts, activity="delegate")
    if ev_name == "Stop":
        return None if is_sub else AgentEvent(agent=agent, session_id=sid, event_type="turn_end", timestamp_ms=ts, reason="done")
    if ev_name == "StopFailure":
        return None if is_sub else AgentEvent(agent=agent, session_id=sid, event_type="turn_end", timestamp_ms=ts, reason="error")
    if ev_name == "Interrupt":
        return None if is_sub else AgentEvent(agent=agent, session_id=sid, event_type="turn_end", timestamp_ms=ts, reason="aborted")
    if ev_name == "PreToolUse":
        tool_name = payload.get("tool_name") or payload.get("tool")
        tool_input = payload.get("tool_input") if "tool_input" in payload else payload
        info = classify_tool(tool_name, tool_input)
        tid = str(payload.get("tool_use_id") or payload.get("call_id") or "")[:64] or None
        return AgentEvent(
            agent=agent,
            session_id=sid,
            event_type="permission_request" if info["act"] == "ask" else "tool_start",
            timestamp_ms=ts,
            activity=info["act"],
            tool_id=tid,
        )
    if ev_name in ("PostToolUse", "PostToolUseFailure"):
        info = classify_tool(payload.get("tool_name"), payload.get("tool_input"))
        tid = str(payload.get("tool_use_id") or payload.get("call_id") or "")[:64] or None
        if ev_name == "PostToolUseFailure" and (
            payload.get("is_interrupt") is True or _DENIED_RE.search(str(payload.get("error") or "")[:300])
        ):
            return AgentEvent(
                agent=agent,
                session_id=sid,
                event_type="tool_end",
                timestamp_ms=ts,
                activity=info["act"],
                outcome="interrupted",
                test_verdict="unknown" if info["test"] else None,
                tool_id=tid,
            )
        code_resp, int_resp, err_resp = extract_exit_code(payload.get("tool_response"))
        code_err, int_err, _ = extract_exit_code(payload.get("error")) if ev_name == "PostToolUseFailure" else (None, False, False)
        code = code_err if code_err is not None else code_resp
        if int_resp or int_err:
            outcome = "interrupted"
        elif agent == "claude":
            outcome = "success" if ev_name == "PostToolUse" else "failure"
        elif info["cat"] == "shell":
            if code == 0 or (code == 1 and info["soft"]):
                outcome = "success"
            elif code is not None or err_resp:
                outcome = "failure"
            else:
                outcome = "unknown"
        else:
            outcome = "failure" if err_resp else ("success" if "tool_response" in payload else "unknown")

        verdict = None
        if info["test"]:
            if info["piped"]:
                verdict = "unknown"
            elif outcome == "success":
                verdict = "pass"
            elif outcome == "failure":
                verdict = "fail"
            else:
                verdict = "unknown"
        return AgentEvent(
            agent=agent,
            session_id=sid,
            event_type="tool_end",
            timestamp_ms=ts,
            activity=info["act"],
            outcome=outcome,
            test_verdict=verdict,
            commit=bool(info["commit"] and outcome == "success"),
            tool_id=tid,
        )
    return None


def normalize_claude_hook(payload: Dict[str, Any], now_ms: Optional[int] = None) -> Optional[AgentEvent]:
    return _normalize_claude_codex("claude", payload, now_ms=now_ms)


def normalize_codex_hook(payload: Dict[str, Any], now_ms: Optional[int] = None) -> Optional[AgentEvent]:
    return _normalize_claude_codex("codex", payload, now_ms=now_ms)


def normalize_agent_payload(agent: str, payload: Dict[str, Any], now_ms: Optional[int] = None) -> Optional[AgentEvent]:
    a = agent.strip().lower()
    if a in ("antigravity", "agy"):
        return normalize_antigravity_hook(payload, now_ms=now_ms)
    if a == "claude":
        return normalize_claude_hook(payload, now_ms=now_ms)
    if a == "codex":
        return normalize_codex_hook(payload, now_ms=now_ms)
    return None


# ---- AgentEvent -> PetStateMachine ActivityEvent converter ------------------------------------

_ACT_TO_STATE: Dict[str, str] = {
    "read": "reading",
    "search": "searching",
    "edit": "coding",
    "run": "running",
    "git": "git",
    "test": "testing",
    "web": "web",
    "delegate": "delegating",
    "plan": "planning",
    "mcp": "mcp",
    "ask": "permission",
    "other": "running",
}


class AgentEventReducer:
    """Tracks verified AI agent session context and converts AgentEvents into PetStateMachine ActivityEvents."""

    def __init__(self) -> None:
        self._last_error_at: Dict[str, int] = {}
        self._subagents: Dict[str, int] = {}
        self._connected_sessions: set[str] = set()

    def apply(self, ev: AgentEvent, now_ms: Optional[int] = None) -> Optional[ActivityEvent]:
        t = ev.timestamp_ms if now_ms is None else int(now_ms)
        key = f"{ev.agent}:{ev.session_id}"

        if ev.event_type == "session_start":
            self._connected_sessions.add(key)
            return ActivityEvent(state="waiting", source="agent", persistent=True, label=f"{ev.agent.title()} connected", timestamp_ms=t)

        if ev.event_type == "session_end":
            self._connected_sessions.discard(key)
            self._subagents.pop(key, None)
            return ActivityEvent(state="disconnected", source="agent", persistent=True, duration_ms=30_000, label="Agent disconnected", timestamp_ms=t)

        self._connected_sessions.add(key)

        if ev.event_type in ("prompt", "thinking"):
            active_subs = self._subagents.get(key, 0)
            state = "delegating" if active_subs > 0 else "thinking"
            return ActivityEvent(state=state, source="agent", persistent=True, label="Thinking" if state == "thinking" else "Subagents working", timestamp_ms=t)

        if ev.event_type == "permission_request":
            return ActivityEvent(state="permission", source="agent", persistent=True, label="Needs approval", timestamp_ms=t)

        if ev.event_type == "permission_denied":
            return ActivityEvent(state="waiting", source="agent", persistent=True, label="Waiting", timestamp_ms=t)

        if ev.event_type == "model_failed":
            self._last_error_at[key] = t
            return ActivityEvent(state="error", source="agent", persistent=False, duration_ms=6000, label="Model error", timestamp_ms=t)

        if ev.event_type == "subagent_start":
            self._subagents[key] = self._subagents.get(key, 0) + 1
            return ActivityEvent(state="delegating", source="agent", persistent=True, label="Subagent running", timestamp_ms=t)

        if ev.event_type == "subagent_stop":
            self._subagents[key] = max(0, self._subagents.get(key, 0) - 1)
            next_state = "delegating" if self._subagents[key] > 0 else "thinking"
            return ActivityEvent(state=next_state, source="agent", persistent=True, label="Working", timestamp_ms=t)

        if ev.event_type == "tool_start":
            state = _ACT_TO_STATE.get(ev.activity or "run", "running")
            last_err = self._last_error_at.get(key)
            if state in ("reading", "searching") and last_err is not None and (t - last_err) < 25_000:
                state = "investigating"
            return ActivityEvent(state=state, source="agent", persistent=True, label=state.title(), timestamp_ms=t)

        if ev.event_type == "tool_end":
            if ev.outcome == "failure" or ev.test_verdict == "fail":
                self._last_error_at[key] = t
                label = "Tests failed" if ev.test_verdict == "fail" else "Tool failed"
                return ActivityEvent(state="error", source="agent", persistent=False, duration_ms=6000, label=label, timestamp_ms=t)
            if ev.test_verdict == "pass":
                return ActivityEvent(state="success", source="agent", persistent=False, duration_ms=4000, label="Tests passed!", timestamp_ms=t)
            if ev.commit and ev.outcome == "success":
                return ActivityEvent(state="success", source="agent", persistent=False, duration_ms=4000, label="Committed!", timestamp_ms=t)
            return ActivityEvent(state="thinking", source="agent", persistent=True, label="Thinking", timestamp_ms=t)

        if ev.event_type == "turn_end":
            if ev.reason == "error":
                self._last_error_at[key] = t
                return ActivityEvent(state="error", source="agent", persistent=False, duration_ms=6000, label="Turn failed", timestamp_ms=t)
            return ActivityEvent(state="finished", source="agent", persistent=False, duration_ms=5000, label="Finished!", timestamp_ms=t)

        return None


# ---- Local-only JSONL Event Spool (zero prompts/paths/commands) -------------------------------

class AgentEventSpool:
    """Reads/writes normalized AgentEvents in a local 0600 JSONL spool file."""

    MAX_LINES = 200

    def __init__(self, path: Path = AGENT_EVENTS_FILE) -> None:
        self.path = path
        self._offset: int = 0
        self._inode: Optional[int] = None

    def append(self, event: AgentEvent) -> None:
        self.path.parent.mkdir(parents=True, exist_ok=True)
        line = json.dumps(event.to_dict(), separators=(",", ":")) + "\n"
        with self.path.open("a", encoding="utf-8") as f:
            f.write(line)
        try:
            os.chmod(self.path, 0o600)
        except OSError:
            pass
        self._trim_if_large()

    def _trim_if_large(self) -> None:
        try:
            if self.path.stat().st_size < 32 * 1024:
                return
            lines = self.path.read_text(encoding="utf-8").splitlines()
            trimmed = lines[-self.MAX_LINES :]
            tmp = self.path.with_suffix(".tmp")
            tmp.write_text("\n".join(trimmed) + "\n", encoding="utf-8")
            os.replace(tmp, self.path)
            os.chmod(self.path, 0o600)
        except OSError:
            pass

    def poll_new(self) -> List[AgentEvent]:
        if not self.path.exists():
            return []
        try:
            st = self.path.stat()
            if self._inode != st.st_ino or st.st_size < self._offset:
                self._offset = 0
                self._inode = st.st_ino
            if st.st_size == self._offset:
                return []
            with self.path.open("r", encoding="utf-8") as f:
                f.seek(self._offset)
                chunk = f.read()
                self._offset = f.tell()
        except OSError:
            return []
        out: List[AgentEvent] = []
        for raw in chunk.splitlines():
            raw = raw.strip()
            if not raw:
                continue
            try:
                ev = AgentEvent.from_dict(json.loads(raw))
                if ev is not None:
                    out.append(ev)
            except json.JSONDecodeError:
                continue
        return out

    def clear(self) -> None:
        self._offset = 0
        try:
            if self.path.exists():
                self.path.unlink()
        except OSError:
            pass
