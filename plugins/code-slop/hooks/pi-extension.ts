/**
 * Runs the hook of code-slop in pi: on input, before and after each tool call that a check needs, and before pi ends a
 * run. It passes an event of the form of Claude Code to the launcher code-slop-hook.sh, as .claude/settings.json and
 * .codex/hooks.json do for Claude Code and Codex, with "client": "pi".
 *
 * - Before a bash or powershell call, the hook checks a text that the command posts and guards a push, and before an
 *   edit or a write it guards the review records (ADR 016 of code-slop). Before a call of any other tool that is not
 *   built into pi, it checks the text of a tool of [[hook.post-tools]], whose name matches the name of the tool in pi.
 *   A refusal ({"permissionDecision": "deny"}) blocks the call with its reason. A question ("ask") goes to the user
 *   with ctx.ui.confirm, and without a UI the call runs with the reason as a note. A systemMessage, such as about a
 *   text that went through with findings, goes to the user with ctx.ui.notify.
 * - After a tool call, violations (exit code 2) are appended to the tool result, which is then marked as an error.
 *   Notes (additionalContext on stdout) are appended without the mark, as is the note of the hook before the call. A
 *   systemMessage, such as about a push without a review record, goes to the user with ctx.ui.notify.
 * - Before pi ends a run, a systemMessage of the hook goes to the user with ctx.ui.notify, also beside a block. A
 *   block of the hook ({"decision": "block"}) adds its reason as a message and continues the run. The extension sets
 *   stop_hook_active after its own block and clears it only on input of the user, not when another extension
 *   continues the run, just as Claude Code keeps it until the next prompt. The hook then counts its
 *   blocks across such runs, so that it cannot keep the agent running forever (ADR 003).
 * - The launcher with --session gets the parts of a session that a repository switches on in [session] of its
 *   code-slop.toml. These are the briefs of the subagent tools, and the last reply of the agent at the end of a run.
 *   Input of the user clears the last reply, so that a run without a text passes no reply of an earlier turn. The
 *   next run gets the findings of that reply as a message before it starts. A block of the launcher with --session
 *   at the end of a run, from the rule no-deferred-work, continues the run as a block of the hook does (ADR 018 of
 *   code-slop). Without a switch, the launcher exits at once.
 * - The launcher exits 1 when a check cannot run, such as without Java 17 or the jar. The stderr of such a run goes to
 *   the user with ctx.ui.notify, as Claude Code and Codex show a hook that failed.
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
// The tools of pi that post no text, and the subagent tools whose call hands a brief to a subagent.
const BUILT_IN = new Set(["read", "edit", "write", "grep", "find", "ls"]);
const BRIEFS = new Set(["Agent", "steer_subagent", "subagent"]);
// The edit tools of pi, whose write below the directory code-slop of the Git directory the launcher refuses (ADR 016).
const GUARDED = new Set(["edit", "write"]);

interface HookResult {
	code: number | null;
	stdout: string;
	stderr: string;
}

function launcher(cwd: string): string | undefined {
	if (process.env.CODE_SLOP_HOOK) return process.env.CODE_SLOP_HOOK;
	// Without Git on the PATH, spawnSync gives no stdout, and the hook finds no launcher, as without a repository.
	const root = spawnSync("git", ["-C", cwd, "rev-parse", "--show-toplevel"], { encoding: "utf8" }).stdout?.trim() ?? "";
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

function runHook(event: object, cwd: string, signal?: AbortSignal, args: string[] = []): Promise<HookResult> {
	const script = launcher(cwd);
	if (!script) return Promise.resolve({ code: 0, stdout: "", stderr: "" });
	return new Promise((resolve) => {
		const child = spawn(shell(), [script, ...args], { cwd, signal });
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
		child.stdin.end(JSON.stringify({ ...event, client: "pi" }));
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

/** The text of the parts of a message of pi. */
function text(message: { content?: unknown }): string {
	const content = message.content;
	if (typeof content === "string") return content;
	if (!Array.isArray(content)) return "";
	return content
		.filter((part) => part && part.type === "text" && typeof part.text === "string")
		.map((part) => part.text)
		.join("\n");
}

interface Notifier {
	hasUI: boolean;
	ui: { notify(message: string, level: "info" | "warning" | "error"): void };
}

/** Shows the user the stderr of a run that could not check, which neither blocks nor passes a finding. */
function warnOnFailure(result: HookResult, ctx: Notifier): void {
	const stderr = result.stderr.trim();
	if (result.code === 0 || result.code === 2 || !stderr || !ctx.hasUI) return;
	ctx.ui.notify(stderr.startsWith("code-slop:") ? stderr : `code-slop: ${stderr}`, "warning");
}

function hookOutput(result: HookResult): Record<string, unknown> | undefined {
	return json(result.stdout)?.hookSpecificOutput as Record<string, unknown> | undefined;
}

export default function (pi: ExtensionAPI) {
	let stopHookActive = false;
	let lastReply: string | undefined;
	let replyNote: string | undefined;
	const notes = new Map<string, string>();

	pi.on("input", async (event, ctx) => {
		if (event.source !== "extension") {
			stopHookActive = false;
			lastReply = undefined;
		}
		const sessionId = ctx.sessionManager.getSessionId();
		const hookEvent = { hook_event_name: "UserPromptSubmit", session_id: sessionId, cwd: ctx.cwd };
		warnOnFailure(await runHook(hookEvent, ctx.cwd, ctx.signal), ctx);
		const session = await runHook(hookEvent, ctx.cwd, ctx.signal, ["--session"]);
		warnOnFailure(session, ctx);
		const context = hookOutput(session)?.additionalContext;
		replyNote = typeof context === "string" && context.trim() ? context.trim() : undefined;
		return { action: "continue" as const };
	});

	pi.on("before_agent_start", async () => {
		const content = replyNote;
		replyNote = undefined;
		if (!content) return undefined;
		return { message: { customType: "code-slop", content, display: false } };
	});

	pi.on("message_end", async (event) => {
		if (event.message?.role === "assistant") {
			const reply = text(event.message);
			if (reply.trim()) lastReply = reply;
		}
		return undefined;
	});

	pi.on("tool_call", async (event, ctx) => {
		const brief = BRIEFS.has(event.toolName);
		if (BUILT_IN.has(event.toolName) && !GUARDED.has(event.toolName)) return undefined;
		const hookEvent = {
			hook_event_name: "PreToolUse",
			session_id: ctx.sessionManager.getSessionId(),
			tool_name: event.toolName,
			tool_input: event.input,
			tool_use_id: event.toolCallId,
			cwd: ctx.cwd,
		};
		const result = await runHook(hookEvent, ctx.cwd, ctx.signal, brief ? ["--session"] : []);
		warnOnFailure(result, ctx);
		const output = hookOutput(result);
		const message = json(result.stdout)?.systemMessage;
		if (typeof message === "string" && ctx.hasUI) ctx.ui.notify(message, "warning");
		const reason = typeof output?.permissionDecisionReason === "string" ? output.permissionDecisionReason : "";
		if (output?.permissionDecision === "deny") return { block: true, reason };
		if (output?.permissionDecision === "ask") {
			if (ctx.hasUI && !(await ctx.ui.confirm("code-slop", `${reason}\n\nLet the call run anyway?`))) {
				return { block: true, reason: `The user did not let the call run. ${reason}` };
			}
			if (!ctx.hasUI) notes.set(event.toolCallId, reason);
			return undefined;
		}
		if (typeof output?.additionalContext === "string" && output.additionalContext.trim()) {
			notes.set(event.toolCallId, output.additionalContext.trim());
		}
		return undefined;
	});

	pi.on("tool_result", async (event, ctx) => {
		const before = notes.get(event.toolCallId);
		notes.delete(event.toolCallId);
		const result = TOOLS.has(event.toolName) ? await runHook(postToolUse(event, ctx), ctx.cwd, ctx.signal) : undefined;
		const context = result ? hookOutput(result)?.additionalContext : undefined;
		const after =
			result?.code === 2
				? result.stderr.trim()
				: result?.code === 0 && typeof context === "string"
					? context.trim()
					: "";
		if (result) warnOnFailure(result, ctx);
		const message = result?.code === 0 ? json(result.stdout)?.systemMessage : undefined;
		if (typeof message === "string" && ctx.hasUI) ctx.ui.notify(message, "warning");
		const added = [before, after].filter((part): part is string => Boolean(part));
		if (added.length === 0) return undefined;
		return {
			content: [...event.content, ...added.map((part) => ({ type: "text" as const, text: part }))],
			structuredContent: event.structuredContent,
			isError: event.isError || result?.code === 2,
		};
	});

	pi.on("agent_before_settle", async (event, ctx) => {
		if (event.outcome !== "completed") return undefined;
		const hookEvent = {
			hook_event_name: "Stop",
			session_id: ctx.sessionManager.getSessionId(),
			stop_hook_active: stopHookActive,
			last_assistant_message: lastReply,
			cwd: ctx.cwd,
		};
		const result = await runHook(hookEvent, ctx.cwd, ctx.signal);
		warnOnFailure(result, ctx);
		const session = await runHook(hookEvent, ctx.cwd, ctx.signal, ["--session"]);
		warnOnFailure(session, ctx);
		const outputs = [json(result.stdout), json(session.stdout)];
		for (const output of outputs) {
			if (typeof output?.systemMessage === "string" && ctx.hasUI) ctx.ui.notify(output.systemMessage, "warning");
		}
		const reasons = outputs.flatMap((output) =>
			output?.decision === "block" && typeof output.reason === "string" ? [output.reason] : [],
		);
		if (reasons.length === 0) return undefined;
		stopHookActive = true;
		return {
			entries: [
				...event.entries,
				...reasons.map((reason) => ({ type: "custom_message", customType: "code-slop", content: reason, display: true })),
			],
			continue: true,
		};
	});
}

/** The event after a tool call of pi, in the form of Claude Code. */
function postToolUse(
	event: { toolName: string; input: unknown },
	ctx: { cwd: string; sessionManager: { getSessionId(): string } },
): object {
	return {
		hook_event_name: "PostToolUse",
		session_id: ctx.sessionManager.getSessionId(),
		tool_name: event.toolName,
		tool_input: event.input,
		cwd: ctx.cwd,
	};
}
