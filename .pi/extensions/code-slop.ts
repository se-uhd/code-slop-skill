/**
 * Runs the hook of code-slop in pi: on input, after each bash, powershell, edit, and write call, and before pi ends a
 * run. It passes an event of the form of Claude Code to the launcher code-slop-hook.sh, as .claude/settings.json and
 * .codex/hooks.json do for Claude Code and Codex.
 *
 * - After a tool call, violations (exit code 2) are appended to the tool result, which is then marked as an error, and
 *   notes (additionalContext on stdout) are appended without the mark.
 * - Before pi ends a run, a block of the hook ({"decision": "block"}) adds its reason as a message and continues the
 *   run. The extension sets stop_hook_active after its own block and clears it only on input of the user, not when
 *   another extension continues the run, just as Claude Code keeps it until the next prompt. The hook then counts its
 *   blocks across such runs, so that it cannot keep the agent running forever (ADR 003).
 *
 * Pi loads this file from .pi/extensions/ once the project is trusted.
 */
import type { ExtensionAPI } from "@earendil-works/pi-coding-agent";
import { spawn, spawnSync } from "node:child_process";
import { existsSync } from "node:fs";
import { delimiter, join } from "node:path";

const LAUNCHERS = [".claude/hooks/code-slop-hook.sh", "plugins/code-slop/hooks/code-slop-hook.sh"];
// The limit of a run of the launcher, the same as the timeout of 120 seconds in .codex/hooks.json.
const TIMEOUT_MS = Number(process.env.CODE_SLOP_HOOK_TIMEOUT_MS) || 120_000;
const TOOLS = new Set(["bash", "powershell", "edit", "write"]);

interface HookResult {
	code: number | null;
	stdout: string;
	stderr: string;
}

function launcher(cwd: string): string | undefined {
	if (process.env.CODE_SLOP_HOOK) return process.env.CODE_SLOP_HOOK;
	const root = spawnSync("git", ["-C", cwd, "rev-parse", "--show-toplevel"], { encoding: "utf8" }).stdout.trim();
	return LAUNCHERS.map((path) => join(root, path)).find((path) => root && existsSync(path));
}

/**
 * The sh of the PATH, or the one of Git for Windows, which puts only Git\cmd on the PATH and keeps sh.exe in Git\bin
 * and Git\usr\bin, three levels above `git --exec-path`, or /bin/sh.
 */
function shell(): string {
	const names = process.platform === "win32" ? ["sh.exe", "sh"] : ["sh"];
	const dirs = (process.env.PATH ?? "").split(delimiter).filter(Boolean);
	const onPath = dirs.flatMap((dir) => names.map((name) => join(dir, name))).find((path) => existsSync(path));
	if (onPath) return onPath;
	const exec = spawnSync("git", ["--exec-path"], { encoding: "utf8" }).stdout?.trim();
	const prefix = exec ? join(exec, "..", "..", "..") : undefined;
	const git = prefix ? [join(prefix, "bin", "sh.exe"), join(prefix, "usr", "bin", "sh.exe")] : [];
	return [...git, "/bin/sh"].find((path) => existsSync(path)) ?? "sh";
}

function runHook(event: object, cwd: string, signal?: AbortSignal): Promise<HookResult> {
	const script = launcher(cwd);
	if (!script) return Promise.resolve({ code: 0, stdout: "", stderr: "" });
	return new Promise((resolve) => {
		const child = spawn(shell(), [script], { cwd, signal });
		let stdout = "";
		let stderr = "";
		child.stdout.on("data", (chunk) => {
			stdout += chunk;
		});
		child.stderr.on("data", (chunk) => {
			stderr += chunk;
		});
		// A child of the launcher, such as the JVM, can keep the pipes open after a kill, so the timer resolves at once.
		const timer = setTimeout(() => {
			child.kill("SIGKILL");
			child.stdout.destroy();
			child.stderr.destroy();
			resolve({ code: null, stdout, stderr: `the hook ran longer than ${TIMEOUT_MS} ms` });
		}, TIMEOUT_MS);
		child.on("error", (error) => {
			clearTimeout(timer);
			resolve({ code: null, stdout, stderr: String(error) });
		});
		child.on("close", (code) => {
			clearTimeout(timer);
			resolve({ code, stdout, stderr });
		});
		child.stdin.on("error", () => {});
		child.stdin.end(JSON.stringify(event));
	});
}

function json(text: string): Record<string, unknown> | undefined {
	try {
		const value = JSON.parse(text);
		return value && typeof value === "object" ? value : undefined;
	} catch {
		return undefined;
	}
}

export default function (pi: ExtensionAPI) {
	let stopHookActive = false;

	pi.on("input", async (event, ctx) => {
		if (event.source !== "extension") stopHookActive = false;
		const sessionId = ctx.sessionManager.getSessionId();
		const hookEvent = { hook_event_name: "UserPromptSubmit", session_id: sessionId, cwd: ctx.cwd };
		await runHook(hookEvent, ctx.cwd, ctx.signal);
		return { action: "continue" as const };
	});

	pi.on("tool_result", async (event, ctx) => {
		if (!TOOLS.has(event.toolName)) return undefined;
		const hookEvent = {
			hook_event_name: "PostToolUse",
			session_id: ctx.sessionManager.getSessionId(),
			tool_name: event.toolName,
			tool_input: event.input,
			cwd: ctx.cwd,
		};
		const result = await runHook(hookEvent, ctx.cwd, ctx.signal);
		const context = json(result.stdout)?.hookSpecificOutput as { additionalContext?: string } | undefined;
		const text =
			result.code === 2 ? result.stderr.trim() : result.code === 0 ? (context?.additionalContext ?? "").trim() : "";
		if (!text) {
			if (result.code !== 0 && result.code !== 2 && result.stderr.trim() && ctx.hasUI) {
				ctx.ui.notify(`code-slop: ${result.stderr.trim()}`, "warning");
			}
			return undefined;
		}
		return {
			content: [...event.content, { type: "text" as const, text }],
			structuredContent: event.structuredContent,
			isError: event.isError || result.code === 2,
		};
	});

	pi.on("agent_before_settle", async (event, ctx) => {
		if (event.outcome !== "completed") return undefined;
		const hookEvent = {
			hook_event_name: "Stop",
			session_id: ctx.sessionManager.getSessionId(),
			stop_hook_active: stopHookActive,
			cwd: ctx.cwd,
		};
		const output = json((await runHook(hookEvent, ctx.cwd, ctx.signal)).stdout);
		if (output?.decision === "block" && typeof output.reason === "string") {
			stopHookActive = true;
			return {
				entries: [...event.entries, { type: "custom_message", customType: "code-slop", content: output.reason, display: true }],
				continue: true,
			};
		}
		if (typeof output?.systemMessage === "string" && ctx.hasUI) ctx.ui.notify(output.systemMessage, "warning");
		return undefined;
	});
}
