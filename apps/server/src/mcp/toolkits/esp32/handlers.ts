import { Esp32ToolUnavailableError, type ThreadId } from "@t3tools/contracts";
import * as Effect from "effect/Effect";

import * as Esp32Service from "../../../esp32/Esp32Service.ts";
import { threadWorkspaceRoot } from "../../../project/threadWorkspaceRoot.ts";
import * as McpInvocationContext from "../../McpInvocationContext.ts";
import * as McpToolAccess from "../../McpToolAccess.ts";
import { Esp32Toolkit, Esp32ScreenshotToolkit, Esp32StandardToolkit } from "./tools.ts";

const requireDeviceAccess = McpInvocationContext.requireThreadMcpCapability("device").pipe(
  Effect.mapError(
    () =>
      new Esp32ToolUnavailableError({
        reason:
          "Agent device access is turned off for this environment. Ask the user to turn on Agent device access in Settings > Integrations > Devices; it applies when the agent session next starts, such as in a new thread.",
      }),
  ),
);

/** The thread's workspace root, which is where an ESP32 project lives. */
const projectDir = Effect.fn("esp32.handlers.projectDir")(function* (threadId: ThreadId) {
  return yield* threadWorkspaceRoot(threadId);
});

const handlers = {
  esp32_compile: McpToolAccess.actsAsCaller((input) =>
    Effect.gen(function* () {
      const scope = yield* requireDeviceAccess;
      const esp32 = yield* Esp32Service.Esp32Service;
      const dir = input.projectDir ?? (yield* projectDir(scope.thread.threadId));
      return yield* esp32.compile({ projectDir: dir, board: input.board });
    }),
  ),
  esp32_run: McpToolAccess.actsAsCaller((input) =>
    Effect.gen(function* () {
      const scope = yield* requireDeviceAccess;
      const esp32 = yield* Esp32Service.Esp32Service;
      const dir = input.projectDir ?? (yield* projectDir(scope.thread.threadId));
      return yield* esp32.run({
        projectDir: dir,
        board: input.board,
        scenario: input.scenario,
        expectText: input.expectText,
        timeoutMs: input.timeoutMs,
        compile: input.compile,
      });
    }),
  ),
  esp32_screenshot: McpToolAccess.readsAsCaller((input) =>
    Effect.gen(function* () {
      const scope = yield* requireDeviceAccess;
      const esp32 = yield* Esp32Service.Esp32Service;
      const dir = input.projectDir ?? (yield* projectDir(scope.thread.threadId));
      const result = yield* esp32.screenshot({ projectDir: dir, scenario: input.scenario });
      if (result.screenshot === null || result.screenshot === undefined) {
        return yield* new Esp32ToolUnavailableError({
          reason:
            "No display screenshot yet. Run esp32_run first; the scenario needs a take-screenshot step to capture the display.",
        });
      }
      return result;
    }),
  ),
} satisfies McpToolAccess.Handlers<typeof Esp32Toolkit.tools>;

const { esp32_screenshot, ...standardHandlers } = handlers;

export const layerStandard = McpToolAccess.toLayer(Esp32StandardToolkit, standardHandlers);

export const layerScreenshot = McpToolAccess.toLayer(Esp32ScreenshotToolkit, { esp32_screenshot });
