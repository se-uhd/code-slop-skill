/**
 * Runs the code-slop hook in pi: on input, before and after each tool call that a check needs, and before pi ends a
 * run. It passes the launcher code-slop-hook.sh an event in the format of Claude Code with "client": "pi", as
 * .claude/settings.json and .codex/hooks.json do for Claude Code and Codex.
 *
 * - Before a bash, powershell, edit, or write call, the launcher applies the push guard (ADR 016 of code-slop), and
 *   before a bash or powershell call it also checks a text that the command posts. Before a call of a tool that is not
 *   built into pi, it checks the text of the tool when [[hook.post-tools]] lists the tool by its name in pi.
 *   A refusal ({"permissionDecision": "deny"}) blocks the call with its reason. A question ("ask") goes to the user
 *   with ctx.ui.confirm. Without a UI, which the event of the call marks with "has_ui": false, no one could be asked.
 *   There the launcher and the CLI answer with a refusal or a note in place of a question, as for Codex, and the
 *   extension blocks a question that comes all the same. A systemMessage, such as about a text that passed with
 *   findings, goes to the user with ctx.ui.notify.
 * - After a tool call, the extension appends violations (exit code 2) to the tool result and marks the result as an
 *   error. It appends notes (additionalContext on stdout) and the note of the hook before the call without the mark.
 *   A systemMessage, such as about a push without a review record, goes to the user with ctx.ui.notify.
 * - Before pi ends a run, a systemMessage of the hook goes to the user with ctx.ui.notify, also next to a block. A
 *   block of the hook ({"decision": "block"}) adds its reason as a message and continues the run. The extension sets
 *   stop_hook_active after its own block and clears it only on user input, not when another extension continues the
 *   run, as Claude Code keeps it until the next prompt. The hook then counts its blocks across such runs, so that it
 *   cannot keep the agent running forever (ADR 003).
 * - With --session, the launcher runs the session checks that a repository switches on in [session] of its
 *   code-slop.toml. It gets the briefs of the subagent tools, and the last reply of the agent at the end of a run. User
 *   input clears the last reply, so that a run without text does not pass on the reply of an earlier turn. The next run
 *   gets the findings on that reply as a message before it starts. A block of the launcher with --session at the end
 *   of a run, from the rule no-deferred-work, continues the run as a block of the hook does (ADR 018 of code-slop).
 *   When the repository switches no session check on, the launcher exits at once.
 * - The launcher exits 1 when a check cannot run, such as without Java 17 or the jar. The extension shows the stderr
 *   of such a run with ctx.ui.notify, as Claude Code and Codex show a failed hook.
 * - Where the checked-out branch lacks the launcher, as a branch from before code-slop does, no check runs. Before a
 *   bash, powershell, edit, or write call, the extension then asks the user in a repository where the push guard ran,
 *   which the state file <git-common-dir>/code-slop/guard marks, as the registration of Claude Code does. Without a
 *   UI, it refuses the call, as the registration of Codex does.
 *
 * Pi loads this file from .pi/extensions/ once the user trusts the project.
 */
import type { ExtensionAPI } from "@earendil-works/pi-coding-agent";
import { spawn, spawnSync } from "node:child_process";
import { existsSync } from "node:fs";
import { delimiter, join } from "node:path";

// The launcher of the repository, which `code-slop vendor` replaces with the configured one.
const LAUNCHER = ".claude/hooks/code-slop-hook.sh";
// Time limit for a launcher run, the same 120 seconds as the timeout in .codex/hooks.json.
const TIMEOUT_MS = Number(process.env.CODE_SLOP_HOOK_TIMEOUT_MS) || 120_000;
const TOOLS = new Set(["bash", "powershell", "edit", "write"]);
// The pi tools that do not post a text, and the subagent tools, which hand a brief to a subagent.
const BUILT_IN = new Set(["read", "edit", "write", "grep", "find", "ls"]);
const BRIEFS = new Set(["Agent", "steer_subagent", "subagent"]);
// The pi edit tools, which the launcher checks for a write below <git-common-dir>/code-slop/ or into the Git
// configuration (ADR 016).
const EDITS = new Set(["edit", "write"]);
// The pi shell tools, whose commands the push guard checks (ADR 016).
const SHELLS = new Set(["bash", "powershell"]);
// The reason of the question where the launcher is missing in a repository where the push guard ran.
const UNCHECKED =
	`code-slop: the launcher ${LAUNCHER} is missing in this worktree, as on a branch from before code-slop, ` +
	"so the push guard cannot check the call (ADR 016).";
// The end of that reason without a UI, where the extension refuses the call.
const WITHOUT_UI =
	" pi runs without a UI, so no one could be asked, and code-slop refused the call. Ask the user to run it in a " +
	"terminal, or to check out a branch with the launcher.";

interface HookResult {
	code: number | null;
	stdout: string;
	stderr: string;
}

/** Finds the launcher of the repository at cwd, or CODE_SLOP_HOOK when it is set. */
function launcher(cwd: string): string | undefined {
	if (process.env.CODE_SLOP_HOOK) return process.env.CODE_SLOP_HOOK;
	// Without Git on the PATH, spawnSync returns no stdout, so the extension finds no launcher, as outside a repository.
	const root = spawnSync("git", ["-C", cwd, "rev-parse", "--show-toplevel"], { encoding: "utf8" }).stdout?.trim() ?? "";
	const script = join(root, LAUNCHER);
	return root && existsSync(script) ? script : undefined;
}

/**
 * Finds sh on the PATH, then in Git for Windows, then /bin/sh. Git for Windows puts only Git\cmd on the PATH and keeps
 * sh.exe in Git\bin and Git\usr\bin, three levels above `git --exec-path`.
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

/**
 * The answer where the repository at cwd lacks the launcher, before a call that the push guard checks in a repository
 * where the guard ran, which <git-common-dir>/code-slop/guard marks (ADR 016). It is a question, or a refusal without a
 * UI. Elsewhere the answer is empty.
 */
function withoutLauncher(event: object, cwd: string): HookResult {
	const nothing = { code: 0, stdout: "", stderr: "" };
	const fields = event as { hook_event_name?: string; tool_name?: string; has_ui?: boolean };
	const tool = fields.tool_name ?? "";
	if (fields.hook_event_name !== "PreToolUse" || !(SHELLS.has(tool) || EDITS.has(tool))) return nothing;
	const args = ["-C", cwd, "rev-parse", "--path-format=absolute", "--git-common-dir"];
	const common = spawnSync("git", args, { encoding: "utf8" }).stdout?.trim();
	if (!common || !existsSync(join(common, "code-slop", "guard"))) return nothing;
	const headless = fields.has_ui === false;
	const answer = {
		hookEventName: "PreToolUse",
		permissionDecision: headless ? "deny" : "ask",
		permissionDecisionReason: headless ? UNCHECKED + WITHOUT_UI : UNCHECKED,
	};
	return { ...nothing, stdout: JSON.stringify({ hookSpecificOutput: answer }) };
}

function runHook(event: object, cwd: string, signal?: AbortSignal, args: string[] = []): Promise<HookResult> {
	const script = launcher(cwd);
	if (!script) return Promise.resolve(withoutLauncher(event, cwd));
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

/** Joins the text parts of a pi message. */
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

/** Shows the user the stderr of a launcher run that could not check, which neither blocks nor reports a finding. */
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
		if (BUILT_IN.has(event.toolName) && !EDITS.has(event.toolName)) return undefined;
		const hookEvent = {
			hook_event_name: "PreToolUse",
			session_id: ctx.sessionManager.getSessionId(),
			tool_name: event.toolName,
			tool_input: event.input,
			tool_use_id: event.toolCallId,
			cwd: ctx.cwd,
			has_ui: ctx.hasUI,
		};
		const result = await runHook(hookEvent, ctx.cwd, ctx.signal, brief ? ["--session"] : []);
		warnOnFailure(result, ctx);
		const output = hookOutput(result);
		const message = json(result.stdout)?.systemMessage;
		if (typeof message === "string" && ctx.hasUI) ctx.ui.notify(message, "warning");
		const reason = typeof output?.permissionDecisionReason === "string" ? output.permissionDecisionReason : "";
		if (output?.permissionDecision === "deny") return { block: true, reason };
		if (output?.permissionDecision === "ask") {
			if (!ctx.hasUI) return { block: true, reason };
			if (await ctx.ui.confirm("code-slop", `${reason}\n\nLet the call run anyway?`)) return undefined;
			return { block: true, reason: `The user did not let the call run. ${reason}` };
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

/** Builds the PostToolUse event for a pi tool call in the format of Claude Code. */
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
