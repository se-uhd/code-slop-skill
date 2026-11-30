// Drives the pi extension of code-slop without pi: `node harness.mjs <extension.ts> <cwd> <steps.json>`. Each step names
// a handler and its event, such as {"on": "input", "event": {"text": "x", "source": "interactive"}}. The harness prints
// one JSON line per step with the result of the handler and the notifications that it showed.
import { readFileSync } from "node:fs";
import { pathToFileURL } from "node:url";

const [extension, cwd, steps] = process.argv.slice(2);
const handlers = {};
const { default: register } = await import(pathToFileURL(extension).href);
register({ on: (name, handler) => (handlers[name] = handler) });
const notes = [];
const ctx = {
	cwd,
	hasUI: process.env.FAKE_NO_UI !== "yes",
	ui: {
		notify: (message, level) => notes.push(`${level}: ${message}`),
		confirm: async (title, message) => {
			notes.push(`confirm: ${message}`);
			return process.env.FAKE_CONFIRM === "yes";
		},
	},
	sessionManager: { getSessionId: () => "pi-1" },
};
for (const step of JSON.parse(readFileSync(steps, "utf8"))) {
	const result = handlers[step.on] ? await handlers[step.on](step.event, ctx) : "no handler";
	console.log(JSON.stringify({ on: step.on, result: result ?? null, notes: notes.splice(0) }));
}
