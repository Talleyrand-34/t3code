import {
  Esp32CompileInput,
  Esp32CompileResult,
  Esp32OperationError,
  Esp32RunInput,
  Esp32RunResult,
  Esp32ScreenshotInput,
  Esp32ScreenshotResult,
  Esp32ToolError,
  Esp32ToolUnavailableError,
} from "@t3tools/contracts";
import { pngDimensions } from "@t3tools/shared/png";
import * as Context from "effect/Context";
import * as Duration from "effect/Duration";
import * as Effect from "effect/Effect";
import * as FileSystem from "effect/FileSystem";
import * as Layer from "effect/Layer";
import * as Path from "effect/Path";
import * as ChildProcessSpawner from "effect/process/ChildProcessSpawner";
import * as ProcessRunner from "../processRunner.ts";

const ARDUINO_CLI = process.env.ARDUINO_CLI ?? "arduino-cli";
const VELXIO_CLI = process.env.VELXIO_CLI ?? "velxio-cli";

const COMPILE_TIMEOUT = Duration.minutes(15);
const RUN_TIMEOUT = Duration.minutes(10);
const DEFAULT_SIMULATION_TIMEOUT_MS = 10_000;

/** Velxio board kind -> arduino-cli FQBN. */
const BOARD_FQBN: Record<string, string> = {
  esp32: "esp32:esp32:esp32",
  "esp32-s3": "esp32:esp32:esp32s3",
  "esp32-c3": "esp32:esp32:esp32c3",
  "esp32-c6": "esp32:esp32:esp32c6",
};

/** Where the ESP32 boot ROM expects each part of a merged flash image. */
const BOOTLOADER_OFFSET = 0x1000;
const PARTITION_OFFSET = 0x8000;
const APP_OFFSET = 0x10000;
const FLASH_SIZE = 4 * 1024 * 1024;

export class Esp32Service extends Context.Service<
  Esp32Service,
  {
    readonly compile: (
      input: Esp32CompileInput,
    ) => Effect.Effect<Esp32CompileResult, Esp32ToolError>;
    readonly run: (input: Esp32RunInput) => Effect.Effect<Esp32RunResult, Esp32ToolError>;
    readonly screenshot: (
      input: Esp32ScreenshotInput,
    ) => Effect.Effect<Esp32ScreenshotResult, Esp32ToolError>;
  }
>()("t3/esp32/Esp32Service") {}

interface ProjectLayout {
  readonly board: string;
  readonly firmware: string;
  readonly scenario: string | undefined;
}

/**
 * Reads the `[velxio]` table of a velxio.toml. Only the flat keys the
 * simulator needs are read; anything else is ignored.
 */
const parseVelxioToml = (text: string): ProjectLayout => {
  const values = new Map<string, string>();
  let inVelxio = false;
  for (const rawLine of text.split(/\r?\n/)) {
    const line = rawLine.replace(/#.*$/, "").trim();
    if (line === "") continue;
    if (line.startsWith("[")) {
      inVelxio = line === "[velxio]";
      continue;
    }
    if (!inVelxio) continue;
    const match = /^([A-Za-z0-9_-]+)\s*=\s*"([^"]*)"$/.exec(line);
    if (match?.[1] !== undefined && match[2] !== undefined) {
      values.set(match[1], match[2]);
    }
  }
  return {
    board: values.get("board") ?? "esp32",
    firmware: values.get("firmware") ?? "firmware/build/firmware.merged.bin",
    scenario: values.get("scenario"),
  };
};

/** A Velxio project keeps the sketch in `<dir>/firmware/<name>/<name>.ino`. */
const sketchFromFirmwarePath = (
  join: (...paths: ReadonlyArray<string>) => string,
  dir: string,
  firmware: string,
): { readonly dir: string; readonly name: string } => {
  const segments = firmware.split("/").filter((segment) => segment !== "");
  const buildIndex = segments.lastIndexOf("build");
  const sketchDir =
    buildIndex > 0
      ? segments.slice(0, buildIndex).join("/")
      : segments.slice(0, Math.max(0, segments.length - 1)).join("/");
  // arduino-cli names the artifacts after the sketch folder, not the image.
  const name =
    sketchDir.split("/").filter((segment) => segment !== "").at(-1) ??
    segments.at(-1)?.replace(/\.(merged\.)?bin$|\.elf$/, "") ??
    "sketch";
  return { dir: join(dir, sketchDir === "" ? "." : sketchDir), name };
};

const mergeFlashImage = (
  bootloader: Uint8Array,
  partitions: Uint8Array,
  app: Uint8Array,
): Uint8Array => {
  const image = new Uint8Array(FLASH_SIZE).fill(0xff);
  image.set(bootloader, BOOTLOADER_OFFSET);
  image.set(partitions, PARTITION_OFFSET);
  image.set(app, APP_OFFSET);
  let end = image.length;
  while (end > APP_OFFSET + 32 && image[end - 1] === 0xff) {
    end -= 1;
  }
  return image.subarray(0, end);
};

export const make = Effect.gen(function* () {
  const fs = yield* FileSystem.FileSystem;
  const path = yield* Path.Path;
  const runner = yield* ProcessRunner.ProcessRunner;

  const readFileIfExists = Effect.fn("Esp32Service.readFileIfExists")(function* (file: string) {
    const exists = yield* fs.exists(file).pipe(Effect.catchCause(() => Effect.succeed(false)));
    if (!exists) return null;
    const bytes = yield* fs.readFile(file).pipe(Effect.catchCause(() => Effect.succeed(null)));
    return bytes;
  });

  const resolveProject = Effect.fn("Esp32Service.resolveProject")(function* (
    projectDir: string,
    boardOverride: string | undefined,
  ) {
    const toml = yield* readFileIfExists(path.join(projectDir, "velxio.toml"));
    if (toml === null) {
      return yield* new Esp32ToolUnavailableError({
        reason: `${projectDir} has no velxio.toml. Point the tool at an ESP32 project directory.`,
      });
    }
    const layout = parseVelxioToml(new TextDecoder().decode(toml));
    const board = boardOverride ?? layout.board;
    if (BOARD_FQBN[board] === undefined) {
      return yield* new Esp32ToolUnavailableError({
        reason: `Board '${board}' has no arduino-cli target. Known boards: ${Object.keys(BOARD_FQBN).join(", ")}.`,
      });
    }
    const sketch = sketchFromFirmwarePath(path.join, projectDir, layout.firmware);
    return {
      dir: projectDir,
      board,
      firmwarePath: path.join(projectDir, layout.firmware),
      scenarioPath:
        layout.scenario === undefined ? undefined : path.join(projectDir, layout.scenario),
      sketchDir: sketch.dir,
      buildDir: path.join(sketch.dir, "build"),
      sketchName: sketch.name,
    };
  });

  const compile = Effect.fn("Esp32Service.compile")(function* (input: Esp32CompileInput) {
    const project = yield* resolveProject(input.projectDir ?? process.cwd(), input.board);
    const fqbn = BOARD_FQBN[project.board]!;

    yield* fs.makeDirectory(project.buildDir).pipe(Effect.ignoreCause);

    const build = yield* runner
      .run({
        command: ARDUINO_CLI,
        args: [
          "compile",
          "--fqbn",
          fqbn,
          "--export-binaries",
          "--output-dir",
          project.buildDir,
          project.sketchDir,
        ],
        timeout: COMPILE_TIMEOUT,
      })
      .pipe(
        Effect.mapError(
          (cause) =>
            new Esp32OperationError({
              operation: "compile",
              reason: "tool_missing",
              cause,
            }),
        ),
      );

    if (build.code !== 0) {
      return {
        projectDir: project.dir,
        board: project.board,
        firmwarePath: project.firmwarePath,
        bytes: 0,
        success: false,
        stdout: build.stdout,
        stderr: build.stderr,
      };
    }

    const app = yield* readFileIfExists(
      path.join(project.buildDir, `${project.sketchName}.bin`),
    );
    const bootloader = yield* readFileIfExists(
      path.join(project.buildDir, `${project.sketchName}.bootloader.bin`),
    );
    const partitions = yield* readFileIfExists(
      path.join(project.buildDir, `${project.sketchName}.partitions.bin`),
    );
    if (app === null || bootloader === null || partitions === null) {
      return yield* new Esp32OperationError({
        operation: "compile",
        reason: "compile_failed",
      });
    }

    const image = mergeFlashImage(bootloader, partitions, app);
    yield* fs.writeFile(project.firmwarePath, image).pipe(
      Effect.mapError(
        (cause) =>
          new Esp32OperationError({
            operation: "compile",
            reason: "compile_failed",
            cause,
          }),
      ),
    );

    return {
      projectDir: project.dir,
      board: project.board,
      firmwarePath: project.firmwarePath,
      bytes: image.byteLength,
      success: true,
      stdout: build.stdout,
      stderr: build.stderr,
    };
  });

  const screenshotPaths = Effect.fn("Esp32Service.screenshotPaths")(function* (
    scenarioPath: string,
  ) {
    const bytes = yield* readFileIfExists(scenarioPath);
    if (bytes === null) return [];
    const text = new TextDecoder().decode(bytes);
    const projectDir = path.dirname(scenarioPath);
    const paths: string[] = [];
    for (const line of text.split(/\r?\n/)) {
      const match = /^\s*save-to:\s*"?([^"\s]+)"?\s*$/.exec(line);
      if (match?.[1] !== undefined) {
        paths.push(path.join(projectDir, match[1]));
      }
    }
    return paths;
  });

  const screenshotFile = Effect.fn("Esp32Service.screenshotFile")(function* (
    scenarioPath: string | undefined,
  ) {
    if (scenarioPath === undefined) return undefined;
    for (const candidate of yield* screenshotPaths(scenarioPath)) {
      if ((yield* readFileIfExists(candidate)) !== null) {
        return candidate;
      }
    }
    return undefined;
  });

  const screenshot = Effect.fn("Esp32Service.screenshot")(function* (
    input: Esp32ScreenshotInput,
  ) {
    const project = yield* resolveProject(input.projectDir ?? process.cwd(), undefined);
    const scenarioPath =
      input.scenario === undefined
        ? project.scenarioPath
        : path.join(project.dir, input.scenario);
    const candidate = yield* screenshotFile(scenarioPath);
    if (candidate === undefined) return { screenshot: null };
    const bytes = yield* readFileIfExists(candidate);
    if (bytes === null) return { screenshot: null };
    const dimensions = pngDimensions(bytes);
    return {
      screenshot: {
        mimeType: "image/png" as const,
        data: Buffer.from(bytes).toString("base64"),
        width: dimensions.width,
        height: dimensions.height,
      },
    };
  });

  const run = Effect.fn("Esp32Service.run")(function* (input: Esp32RunInput) {
    const project = yield* resolveProject(input.projectDir ?? process.cwd(), input.board);

    if (input.compile !== false) {
      const compiled = yield* compile({ projectDir: project.dir, board: project.board });
      if (!compiled.success) {
        return yield* new Esp32OperationError({
          operation: "compile",
          reason: "compile_failed",
        });
      }
    }

    const scenarioPath =
      input.scenario === undefined
        ? project.scenarioPath
        : path.join(project.dir, input.scenario);
    const serialLogPath = path.join(project.buildDir, "serial.log");
    yield* fs.makeDirectory(project.buildDir).pipe(Effect.ignoreCause);

    const args = ["run"];
    if (scenarioPath !== undefined) {
      args.push("--scenario", scenarioPath);
    }
    if (input.expectText !== undefined) {
      args.push("--expect-text", input.expectText);
    }
    args.push("--timeout", String(input.timeoutMs ?? DEFAULT_SIMULATION_TIMEOUT_MS));
    args.push("--serial-log-file", serialLogPath);
    args.push(project.dir);

    const result = yield* runner
      .run({
        command: VELXIO_CLI,
        args,
        timeout: RUN_TIMEOUT,
      })
      .pipe(
        Effect.mapError(
          (cause) =>
            new Esp32OperationError({
              operation: "run",
              reason: "tool_missing",
              cause,
            }),
        ),
      );

    const serialBytes = yield* readFileIfExists(serialLogPath);
    const exitCode = result.code ?? 1;

    return {
      projectDir: project.dir,
      board: project.board,
      exitCode,
      passed: exitCode === 0,
      serial: serialBytes === null ? "" : new TextDecoder().decode(serialBytes),
      screenshotPath: yield* screenshotFile(scenarioPath),
      logs: `${result.stdout}${result.stderr}`,
    };
  });

  return Esp32Service.of({ compile, run, screenshot });
});

export const layer: Layer.Layer<
  Esp32Service,
  never,
  | FileSystem.FileSystem
  | Path.Path
  | ChildProcessSpawner.ChildProcessSpawner
> = Layer.effect(Esp32Service, make).pipe(Layer.provide(ProcessRunner.layer));
