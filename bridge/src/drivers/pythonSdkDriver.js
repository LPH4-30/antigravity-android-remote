import { spawn, execFileSync } from 'node:child_process';
import {
  DEFAULT_EXECUTION_POLICY,
  DEFAULT_MODEL_ID,
  DEFAULT_MODELS,
  EXECUTION_POLICY_TURBO,
  formatUserFacingError,
  normalizeExecutionPolicy,
} from './base.js';
import { buildPromptWithAttachments } from './desktopApiDriver.js';

const GEMINI_THINKING_LEVELS = new Set(['minimal', 'low', 'medium', 'high', 'xhigh']);

/**
 * Normalizes an Antigravity model ID for `google-antigravity` Python SDK (`LocalAgentConfig`).
 *
 * In `google-antigravity` >= 0.1.24, Gemini base model names (e.g. `gemini-4-neon`,
 * `gemini-4-hydrogen`, `gemini-3.8-flash`) are configured alongside `GeminiModelOptions`
 * with `ThinkingLevel` (`minimal`, `low`, `medium`, `high`, `xhigh`). Non-Gemini model IDs
 * (e.g. `claude-opus-5-5-high`, `gpt-oss-120b-medium`) are forwarded verbatim.
 */
export function parseSdkModelSpec(modelId) {
  const rawModel = String(modelId || DEFAULT_MODEL_ID).trim() || DEFAULT_MODEL_ID;
  const isGemini = rawModel.toLowerCase().startsWith('gemini-');
  if (!isGemini) {
    return {
      rawModel,
      baseModel: rawModel,
      thinkingLevel: null,
      isGemini: false,
    };
  }

  const parts = rawModel.split('-').filter(Boolean);
  let thinkingLevel = null;
  if (parts.length > 2) {
    const tail = parts[parts.length - 1].toLowerCase();
    if (GEMINI_THINKING_LEVELS.has(tail)) {
      thinkingLevel = tail;
      parts.pop();
    }
  }

  // Strip internal routing qualifiers such as "tiered" (e.g. gemini-4-hydrogen-tiered-high)
  const cleaned = parts.filter((part) => part.toLowerCase() !== 'tiered');
  const baseModel = cleaned.length >= 2 ? cleaned.join('-') : rawModel;

  return {
    rawModel,
    baseModel,
    thinkingLevel,
    isGemini: true,
  };
}

/**
 * Discovers a Python executable that has `google.antigravity` installed.
 * Checks BRIDGE_PYTHON first, then all `python`/`python3` binaries on PATH.
 */
export function detectPythonSdk() {
  const candidates = [];
  if (process.env.BRIDGE_PYTHON) {
    candidates.push(process.env.BRIDGE_PYTHON);
  }

  // On Windows, `where.exe python` can list multiple installed versions (e.g. 3.10, 3.12, 3.13)
  try {
    const cmd = process.platform === 'win32' ? 'where.exe' : 'which';
    const out = execFileSync(cmd, ['python'], {
      encoding: 'utf8',
      stdio: ['ignore', 'pipe', 'ignore'],
      windowsHide: true,
    });
    for (const line of out.split(/\r?\n/)) {
      const trimmed = line.trim();
      if (trimmed && !candidates.includes(trimmed)) {
        candidates.push(trimmed);
      }
    }
  } catch {
    // ignore
  }

  for (const fallback of ['python', 'python3']) {
    if (!candidates.includes(fallback)) candidates.push(fallback);
  }

  for (const py of candidates) {
    try {
      execFileSync(py, ['-c', 'import google.antigravity'], {
        stdio: 'ignore',
        windowsHide: true,
        timeout: 4000,
      });
      return py;
    } catch {
      // try next interpreter
    }
  }
  return null;
}

export const PY_RUNNER_SCRIPT = `
import asyncio
import json
import os
import sys
import uuid
from google.antigravity import Agent, LocalAgentConfig, CapabilitiesConfig

try:
    from google.antigravity import BuiltinTools
    from google.antigravity.types import SessionContinuationMode
    from google.antigravity.hooks import policy as agy_policy
    from google.antigravity.hooks.hooks import HookResult, pre_tool_call_decide
    HAS_APPROVAL_HOOKS = True
except ImportError:
    HAS_APPROVAL_HOOKS = False
    BuiltinTools = None
    SessionContinuationMode = None
    agy_policy = None
    HookResult = None
    pre_tool_call_decide = None

try:
    from google.antigravity import (
        ModelTarget,
        ModelType,
        GeminiAPIEndpoint,
        VertexEndpoint,
        GeminiModelOptions,
        ThinkingLevel,
    )
    HAS_MODEL_TARGET_API = True
except ImportError:
    HAS_MODEL_TARGET_API = False

GEMINI_THINKING_LEVELS = {"minimal", "low", "medium", "high", "xhigh"}

def normalize_policy(raw):
    val = str(raw or "").strip().lower()
    if val in ("turbo", "always_proceed", "always-proceed", "auto"):
        return "turbo"
    return "request_review"

def build_model_arg(model_id, base_model=None, thinking_level=None):
    raw = (model_id or "").strip()
    if not raw:
        return None
    if not HAS_MODEL_TARGET_API:
        return raw

    if raw.lower().startswith("gemini-"):
        if base_model is None:
            parts = [p for p in raw.split("-") if p]
            if len(parts) > 2 and parts[-1].lower() in GEMINI_THINKING_LEVELS:
                thinking_level = parts.pop().lower()
            parts = [p for p in parts if p.lower() != "tiered"]
            base_model = "-".join(parts) if len(parts) >= 2 else raw
        if thinking_level and thinking_level.lower() in GEMINI_THINKING_LEVELS:
            options = GeminiModelOptions(
                thinking_level=ThinkingLevel(thinking_level.lower())
            )
            use_vertex = (
                os.environ.get("GOOGLE_GENAI_USE_VERTEXAI", "").lower() in ("true", "1")
                or os.environ.get("GOOGLE_GENAI_USE_ENTERPRISE", "").lower() in ("true", "1")
            )
            endpoint = VertexEndpoint(options=options) if use_vertex else GeminiAPIEndpoint(options=options)
            return ModelTarget(
                name=base_model,
                types=[ModelType.TEXT],
                endpoint=endpoint,
            )
        return base_model

    return raw

def emit(obj):
    sys.stdout.write(json.dumps(obj, ensure_ascii=False) + "\\n")
    sys.stdout.flush()

async def main():
    first_line = await asyncio.to_thread(sys.stdin.readline)
    if not first_line:
        return
    req = json.loads(first_line)
    prompt = req["prompt"]
    model = req.get("model") or None
    base_model = req.get("baseModel") or None
    thinking_level = req.get("thinkingLevel") or None
    workspace = req.get("workspacePath") or None
    conv_id = req.get("conversationId") or None

    policy_state = {"mode": normalize_policy(req.get("executionPolicy"))}
    pending_approvals = {}
    resume_event = asyncio.Event()
    resume_event.set()
    stop_reader = asyncio.Event()

    async def read_control_commands():
        while not stop_reader.is_set():
            line = await asyncio.to_thread(sys.stdin.readline)
            if not line:
                break
            line = line.strip()
            if not line:
                continue
            try:
                cmd = json.loads(line)
            except Exception:
                continue
            cmd_type = cmd.get("type")
            if cmd_type == "pause":
                resume_event.clear()
            elif cmd_type == "resume":
                resume_event.set()
            elif cmd_type == "set_policy":
                new_mode = normalize_policy(cmd.get("policy"))
                policy_state["mode"] = new_mode
                if new_mode == "turbo":
                    for apr_id, fut in list(pending_approvals.items()):
                        if not fut.done():
                            fut.set_result({"allow": True, "reason": "Switched to Turbo mode"})
                        pending_approvals.pop(apr_id, None)
            elif cmd_type == "approval_response":
                apr_id = str(cmd.get("approvalId") or "")
                fut = pending_approvals.pop(apr_id, None)
                if fut is not None and not fut.done():
                    fut.set_result({
                        "allow": bool(cmd.get("allow")),
                        "reason": str(cmd.get("reason") or ""),
                    })

    kwargs = {
        "capabilities": CapabilitiesConfig(),
    }
    resolved_model = build_model_arg(model, base_model, thinking_level)
    if resolved_model is not None:
        kwargs["model"] = resolved_model
    if workspace:
        kwargs["workspaces"] = [workspace]
    if conv_id:
        kwargs["conversation_id"] = conv_id
        if SessionContinuationMode is not None:
            kwargs["session_continuation_mode"] = SessionContinuationMode.CREATE_OR_RESUME

    if HAS_APPROVAL_HOOKS and agy_policy is not None and pre_tool_call_decide is not None:
        run_cmd_name = (
            BuiltinTools.RUN_COMMAND.value
            if BuiltinTools is not None and hasattr(BuiltinTools, "RUN_COMMAND")
            else "run_command"
        )

        @pre_tool_call_decide
        async def approve_run_command(tool_call):
            if not resume_event.is_set():
                await resume_event.wait()
            tool_name = str(getattr(tool_call, "name", "") or "")
            if tool_name != run_cmd_name:
                return HookResult(allow=True)
            if policy_state["mode"] == "turbo":
                return HookResult(allow=True)

            raw_args = getattr(tool_call, "args", None) or {}
            args_dict = raw_args if isinstance(raw_args, dict) else {}
            command_str = str(
                args_dict.get("CommandLine")
                or args_dict.get("command")
                or args_dict.get("cmd")
                or ""
            )
            cwd_str = str(args_dict.get("Cwd") or args_dict.get("cwd") or workspace or "")
            tool_call_id = str(getattr(tool_call, "id", None) or f"tc_{uuid.uuid4().hex[:8]}")
            approval_id = f"apr_{uuid.uuid4().hex[:12]}"

            loop = asyncio.get_running_loop()
            fut = loop.create_future()
            pending_approvals[approval_id] = fut

            emit({
                "type": "approval_required",
                "approval": {
                    "id": approval_id,
                    "toolCallId": tool_call_id,
                    "toolName": tool_name,
                    "command": command_str,
                    "cwd": cwd_str,
                    "args": args_dict,
                },
            })

            decision = await fut
            if decision.get("allow"):
                return HookResult(allow=True)
            deny_reason = decision.get("reason") or "User rejected this command on mobile."
            return HookResult(allow=False, message=deny_reason)

        kwargs["policies"] = [agy_policy.allow_all()]
        kwargs["hooks"] = [approve_run_command]

    reader_task = asyncio.create_task(read_control_commands())
    try:
        config = LocalAgentConfig(**kwargs)
        async with Agent(config) as agent:
            if getattr(agent, "conversation_id", None):
                emit({"type": "session_id", "session_id": str(agent.conversation_id)})

            response = await agent.chat(prompt)

            async def pump_tokens():
                async for token in response:
                    if token:
                        emit({"type": "delta", "delta": str(token)})

            async def pump_thoughts():
                thoughts = getattr(response, "thoughts", None)
                if thoughts is None:
                    return
                async for thought in thoughts:
                    if thought:
                        emit({"type": "thinking", "delta": str(thought)})

            async def pump_tools():
                tool_calls = getattr(response, "tool_calls", None)
                if tool_calls is None:
                    return
                idx = 0
                async for call in tool_calls:
                    idx += 1
                    tc_id = str(getattr(call, "id", None) or f"pytc_{idx}")
                    name = str(getattr(call, "name", "tool"))
                    args = getattr(call, "args", {}) or {}
                    emit({"type": "tool_call", "tool_call_id": tc_id, "name": name, "args": args})

            await asyncio.gather(pump_tokens(), pump_thoughts(), pump_tools())
    finally:
        stop_reader.set()
        resume_event.set()
        for apr_id, fut in list(pending_approvals.items()):
            if not fut.done():
                fut.set_result({"allow": False, "reason": "Session ended"})
            pending_approvals.pop(apr_id, None)
        reader_task.cancel()

if __name__ == "__main__":
    asyncio.run(main())
`;

/**
 * Wraps the \`google-antigravity\` Python SDK (\`Agent\`, \`LocalAgentConfig\`) via a child process.
 */
export class PythonSdkDriver {
  constructor(pythonBin = 'python') {
    this.id = 'python-sdk';
    this.pythonBin = pythonBin;
  }

  getStatus() {
    return {
      driver: this.id,
      ready: true,
      supportsExecutionPolicy: true,
      message: `google-antigravity Python SDK detected (${this.pythonBin})`,
    };
  }

  getModels() {
    return {
      driver: this.id,
      defaultModel: DEFAULT_MODEL_ID,
      models: [...DEFAULT_MODELS],
    };
  }

  runTurn({ session, prompt, model, executionPolicy, attachments = [], callbacks, signal }) {
    return new Promise((resolve, reject) => {
      const child = spawn(this.pythonBin, ['-u', '-c', PY_RUNNER_SCRIPT], {
        cwd: session.workspacePath || process.cwd(),
        windowsHide: true,
        stdio: ['pipe', 'pipe', 'pipe'],
      });

      const writeControlLine = (obj) => {
        try {
          if (!child.killed && child.stdin && !child.stdin.destroyed && child.stdin.writable) {
            child.stdin.write(`${JSON.stringify(obj)}\n`);
          }
        } catch {
          // ignore broken pipe on exit
        }
      };

      const closeStdin = () => {
        try {
          if (child.stdin && !child.stdin.destroyed) {
            child.stdin.end();
          }
        } catch {
          // ignore
        }
      };

      const killChild = () => {
        closeStdin();
        try {
          if (process.platform === 'win32' && child.pid) {
            spawn('taskkill', ['/pid', String(child.pid), '/t', '/f'], { windowsHide: true });
          } else {
            child.kill('SIGTERM');
          }
        } catch {
          // ignore
        }
      };

      if (signal) {
        if (signal.aborted) {
          killChild();
          resolve({ cancelled: true });
          return;
        }
        signal.addEventListener('abort', killChild, { once: true });
      }

      callbacks.onControlReady?.({
        setPaused: (paused) => {
          writeControlLine({ type: paused ? 'pause' : 'resume' });
        },
        setPolicy: (nextPolicy) => {
          writeControlLine({
            type: 'set_policy',
            policy: normalizeExecutionPolicy(nextPolicy, DEFAULT_EXECUTION_POLICY),
          });
        },
        resolveApproval: ({ approvalId, allow, reason }) => {
          writeControlLine({
            type: 'approval_response',
            approvalId: String(approvalId || ''),
            allow: Boolean(allow),
            reason: String(reason || ''),
          });
        },
      });

      const promptWithAttachments = buildPromptWithAttachments(prompt, attachments);
      const modelSpec = parseSdkModelSpec(model || DEFAULT_MODEL_ID);
      const effectivePolicy = normalizeExecutionPolicy(
        executionPolicy || session?.executionPolicy,
        DEFAULT_EXECUTION_POLICY
      );

      writeControlLine({
        prompt: promptWithAttachments,
        model: modelSpec.rawModel,
        baseModel: modelSpec.baseModel,
        thinkingLevel: modelSpec.thinkingLevel,
        workspacePath: session.workspacePath || null,
        conversationId: session.externalSessionId || null,
        executionPolicy: effectivePolicy,
      });

      let buf = '';
      let stderrText = '';
      child.stdout.on('data', (chunk) => {
        buf += chunk.toString('utf8');
        let idx;
        while ((idx = buf.indexOf('\n')) >= 0) {
          const line = buf.slice(0, idx).trim();
          buf = buf.slice(idx + 1);
          if (!line) continue;
          this._handleLine(line, session, callbacks);
        }
      });

      child.stderr.on('data', (chunk) => {
        const text = chunk.toString('utf8');
        stderrText += text;
        callbacks.onTerminalLog({
          command: 'google-antigravity-sdk',
          stream: 'stderr',
          chunk: text,
        });
      });

      child.on('error', (err) => {
        closeStdin();
        reject(err);
      });
      child.on('close', (code) => {
        closeStdin();
        if (buf.trim()) {
          this._handleLine(buf.trim(), session, callbacks);
        }
        if (signal?.aborted) {
          resolve({ cancelled: true });
          return;
        }
        if (code !== 0) {
          const cleanMsg = formatUserFacingError(
            stderrText.trim() || `Python SDK runner exited with code ${code}`
          );
          reject(new Error(cleanMsg));
          return;
        }
        resolve({ cancelled: false });
      });
    });
  }

  _handleLine(line, session, callbacks) {
    let evt;
    try {
      evt = JSON.parse(line);
    } catch {
      callbacks.onDelta(line + '\n');
      return;
    }

    if (evt.type === 'session_id' && evt.session_id) {
      session.externalSessionId = evt.session_id;
    } else if (evt.type === 'approval_required' && evt.approval) {
      callbacks.onApprovalRequired?.(evt.approval);
    } else if (evt.type === 'thinking') {
      callbacks.onThinking(evt.delta || '');
    } else if (evt.type === 'tool_call') {
      callbacks.onToolCall({
        toolCallId: evt.tool_call_id,
        name: evt.name || 'tool',
        args: evt.args || {},
      });
    } else if (evt.type === 'tool_result') {
      callbacks.onToolResult({
        toolCallId: evt.tool_call_id,
        name: evt.name || 'tool',
        status: evt.error ? 'error' : 'completed',
        output: evt.output ?? '',
        error: evt.error ?? null,
      });
    } else if (evt.type === 'delta') {
      callbacks.onDelta(evt.delta || '');
    }
  }
}
