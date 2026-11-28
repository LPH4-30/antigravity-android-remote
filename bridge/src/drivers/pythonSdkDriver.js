import { spawn, execFileSync } from 'node:child_process';
import { DEFAULT_MODEL_ID, DEFAULT_MODELS, formatUserFacingError } from './base.js';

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
from google.antigravity import Agent, LocalAgentConfig, CapabilitiesConfig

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
    req = json.loads(sys.stdin.read())
    prompt = req["prompt"]
    model = req.get("model") or None
    base_model = req.get("baseModel") or None
    thinking_level = req.get("thinkingLevel") or None
    workspace = req.get("workspacePath") or None
    conv_id = req.get("conversationId") or None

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

if __name__ == "__main__":
    asyncio.run(main())
`;

/**
 * Wraps the `google-antigravity` Python SDK (`Agent`, `LocalAgentConfig`) via a child process.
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

  runTurn({ session, prompt, model, callbacks, signal }) {
    return new Promise((resolve, reject) => {
      const child = spawn(this.pythonBin, ['-u', '-c', PY_RUNNER_SCRIPT], {
        cwd: session.workspacePath || process.cwd(),
        windowsHide: true,
        stdio: ['pipe', 'pipe', 'pipe'],
      });

      const killChild = () => {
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

      const modelSpec = parseSdkModelSpec(model || DEFAULT_MODEL_ID);
      child.stdin.write(
        JSON.stringify({
          prompt,
          model: modelSpec.rawModel,
          baseModel: modelSpec.baseModel,
          thinkingLevel: modelSpec.thinkingLevel,
          workspacePath: session.workspacePath || null,
          conversationId: session.externalSessionId || null,
        })
      );
      child.stdin.end();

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

      child.on('error', reject);
      child.on('close', (code) => {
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
