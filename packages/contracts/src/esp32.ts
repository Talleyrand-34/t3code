import { Schema } from "effect";

/**
 * An ESP32 project on disk: a `velxio.toml`, a `diagram.json` circuit, a
 * scenario and the firmware sketch. The agent drives it through the Velxio
 * simulator, so the same project is both the simulation and the board.
 */
export const Esp32CompileInput = Schema.Struct({
  projectDir: Schema.optional(
    Schema.String.annotate({
      description: "Project directory. Defaults to the thread's workspace root.",
    }),
  ),
  board: Schema.optional(
    Schema.String.annotate({
      description:
        "Velxio board kind, e.g. 'esp32' or 'esp32-s3'. Defaults to the project's velxio.toml.",
    }),
  ),
});
export type Esp32CompileInput = typeof Esp32CompileInput.Type;

export const Esp32CompileResult = Schema.Struct({
  projectDir: Schema.String,
  board: Schema.String,
  firmwarePath: Schema.String,
  bytes: Schema.Int,
  success: Schema.Boolean,
  stdout: Schema.String,
  stderr: Schema.String,
});
export type Esp32CompileResult = typeof Esp32CompileResult.Type;

export const Esp32RunInput = Schema.Struct({
  projectDir: Schema.optional(
    Schema.String.annotate({
      description: "Project directory. Defaults to the thread's workspace root.",
    }),
  ),
  board: Schema.optional(
    Schema.String.annotate({
      description:
        "Velxio board kind, e.g. 'esp32' or 'esp32-s3'. Defaults to the project's velxio.toml.",
    }),
  ),
  scenario: Schema.optional(
    Schema.String.annotate({
      description: "Scenario file, relative to the project. Defaults to velxio.toml.",
    }),
  ),
  expectText: Schema.optional(
    Schema.String.annotate({
      description: "Fail the run unless this text appears on the serial port.",
    }),
  ),
  timeoutMs: Schema.optional(
    Schema.Number.annotate({
      description: "Simulated-time budget for the run. Defaults to 10000.",
    }),
  ),
  compile: Schema.optional(
    Schema.Boolean.annotate({
      description: "Compile the sketch first. Default true.",
    }),
  ),
  includeImage: Schema.optional(
    Schema.Boolean.annotate({
      description: "Return the display screenshot as an image. Default true.",
    }),
  ),
});
export type Esp32RunInput = typeof Esp32RunInput.Type;

export const Esp32Screenshot = Schema.Struct({
  mimeType: Schema.Literal("image/png"),
  data: Schema.String,
  width: Schema.Int,
  height: Schema.Int,
});
export type Esp32Screenshot = typeof Esp32Screenshot.Type;

export const Esp32ScreenshotInput = Schema.Struct({
  projectDir: Schema.optional(
    Schema.String.annotate({
      description: "Project directory. Defaults to the thread's workspace root.",
    }),
  ),
  scenario: Schema.optional(
    Schema.String.annotate({
      description: "Scenario file, relative to the project. Defaults to velxio.toml.",
    }),
  ),
});
export type Esp32ScreenshotInput = typeof Esp32ScreenshotInput.Type;

export const Esp32ScreenshotResult = Schema.Struct({
  screenshot: Schema.optional(Schema.NullOr(Esp32Screenshot)),
});
export type Esp32ScreenshotResult = typeof Esp32ScreenshotResult.Type;

export const Esp32RunResult = Schema.Struct({
  projectDir: Schema.String,
  board: Schema.String,
  exitCode: Schema.Int,
  passed: Schema.Boolean,
  serial: Schema.String,
  screenshotPath: Schema.optional(Schema.String),
  logs: Schema.String,
});
export type Esp32RunResult = typeof Esp32RunResult.Type;

export class Esp32ToolUnavailableError extends Schema.TaggedError<Esp32ToolUnavailableError>()(
  "Esp32ToolUnavailableError",
  {
    reason: Schema.String,
    cause: Schema.optional(Schema.Defect()),
  },
) {
  override get message(): string {
    return this.reason;
  }
}

export class Esp32OperationError extends Schema.TaggedError<Esp32OperationError>()(
  "Esp32OperationError",
  {
    operation: Schema.String,
    reason: Schema.Literals([
      "tool_missing",
      "project_invalid",
      "compile_failed",
      "run_failed",
      "screenshot_missing",
    ]),
    exitCode: Schema.optional(Schema.Int),
    cause: Schema.optional(Schema.Defect()),
  },
) {
  override get message(): string {
    const detail = this.exitCode === undefined ? "" : ` (exit code ${this.exitCode})`;
    return `ESP32 ${this.operation} failed: ${this.reason}${detail}.`;
  }
}

export const Esp32ToolError = Schema.Union([Esp32ToolUnavailableError, Esp32OperationError]);
export type Esp32ToolError = typeof Esp32ToolError.Type;
