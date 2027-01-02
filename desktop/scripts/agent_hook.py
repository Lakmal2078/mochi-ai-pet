#!/usr/bin/env python3
"""Lightweight local command-hook bridge for AI coding agents -> Mochi AI Pet.

Reads official hook JSON on stdin from Antigravity CLI (`agy`), Claude Code,
or OpenAI Codex, strips all sensitive content (prompts, paths, commands, outputs),
writes only a sanitized normalized AgentEvent to ~/.config/mochi-ai-pet/agent-events.jsonl,
and always emits `{}` on stdout so the host agent is never blocked or altered.

Usage:
    python3 desktop/scripts/agent_hook.py --agent antigravity
    python3 desktop/scripts/agent_hook.py --agent claude
    python3 desktop/scripts/agent_hook.py --agent codex
"""

from __future__ import annotations

import argparse
import json
from pathlib import Path
import sys

# Ensure desktop/ is importable when invoked from any working directory
_DESKTOP_DIR = Path(__file__).resolve().parents[1]
if str(_DESKTOP_DIR) not in sys.path:
    sys.path.insert(0, str(_DESKTOP_DIR))

from src.agent_events import AgentEventSpool, normalize_agent_payload  # noqa: E402


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Mochi AI Pet local agent hook bridge")
    parser.add_argument("--agent", required=True, choices=["antigravity", "claude", "codex"])
    parser.add_argument("--spool", default="", help="Optional custom JSONL spool path")
    args = parser.parse_args(argv)

    try:
        raw = sys.stdin.read()
        if raw.strip():
            payload = json.loads(raw.lstrip("\ufeff"))
            event = normalize_agent_payload(args.agent, payload)
            if event is not None:
                spool = AgentEventSpool(Path(args.spool)) if args.spool else AgentEventSpool()
                spool.append(event)
    except Exception:
        # Fail-open: never block or crash the host agent
        pass

    sys.stdout.write("{}\n")
    sys.stdout.flush()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
