import {
  Esp32CompileInput,
  Esp32CompileResult,
  Esp32RunInput,
  Esp32RunResult,
  Esp32ScreenshotInput,
  Esp32ScreenshotResult,
  Esp32ToolError,
  OrchestratorMcpFailure,
} from "@t3tools/contracts";
import { Tool, Toolkit } from "effect/ai";
import * as Schema from "effect/Schema";

import * as Esp32Service from "../../../esp32/Esp32Service.ts";
import * as ProjectService from "../../../project/ProjectService.ts";
import * as ThreadManagementService from "../../../orchestration-v2/ThreadManagementService.ts";
import * as McpInvocationContext from "../../McpInvocationContext.ts";

const dependencies = [
  McpInvocationContext.McpInvocationContext,
  Esp32Service.Esp32Service,
  // The tools default to the thread's workspace root, which is where the
  // ESP32 project lives.
  ThreadManagementService.ThreadManagementService,
  ProjectService.ProjectService,
];

const Esp32ToolFailure = Schema.Union([Esp32ToolError, OrchestratorMcpFailure]);

const Esp32CompileTool = Tool.make("esp32_compile", {
  description:
    "Compile an ESP32 sketch for the Velxio simulator with arduino-cli. Returns the compiler output and the merged flash image path.",
  parameters: Esp32CompileInput,
  success: Esp32CompileResult,
  failure: Esp32ToolFailure,
  dependencies,
})
  .annotate(Tool.Title, "Compile ESP32 firmware")
  .annotate(Tool.Readonly, false)
  .annotate(Tool.Destructive, false)
  .annotate(Tool.Idempotent, true)
  .annotate(Tool.OpenWorld, false);

const Esp32RunTool = Tool.make("esp32_run", {
  description:
    "Run ESP32 firmware in the Velxio simulator and return its serial output. Compiles the sketch first unless compile is false.",
  parameters: Esp32RunInput,
  success: Esp32RunResult,
  failure: Esp32ToolFailure,
  dependencies,
})
  .annotate(Tool.Title, "Run ESP32 firmware")
  .annotate(Tool.Readonly, false)
  .annotate(Tool.Destructive, false)
  .annotate(Tool.Idempotent, false)
  .annotate(Tool.OpenWorld, true);

export const Esp32ScreenshotTool = Tool.make("esp32_screenshot", {
  description:
    "Get a PNG of the display the last ESP32 simulation drew. Call after esp32_run.",
  parameters: Esp32ScreenshotInput,
  success: Esp32ScreenshotResult,
  failure: Esp32ToolFailure,
  dependencies,
})
  .annotate(Tool.Title, "Screenshot ESP32 display")
  .annotate(Tool.Readonly, true)
  .annotate(Tool.Destructive, false)
  .annotate(Tool.Idempotent, true)
  .annotate(Tool.OpenWorld, false);

export const Esp32StandardToolkit = Toolkit.make(Esp32CompileTool, Esp32RunTool);

export const Esp32ScreenshotToolkit = Toolkit.make(Esp32ScreenshotTool);

export const Esp32Toolkit = Toolkit.make(Esp32CompileTool, Esp32RunTool, Esp32ScreenshotTool);
