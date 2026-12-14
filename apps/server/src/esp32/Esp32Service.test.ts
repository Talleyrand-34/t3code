import { describe, expect, it } from "@effect/vitest";
import * as Effect from "effect/Effect";
import * as FileSystem from "effect/FileSystem";
import * as Path from "effect/Path";
import { NodeFileSystem } from "@effect/platform-node";

import * as ProcessRunner from "../processRunner.ts";
import * as Esp32Service from "./Esp32Service.ts";

const APP_MAGIC = 0xe9;
const PNG_HEADER = new Uint8Array([
  0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0x00, 0x00, 0x00, 0x0d, 0x49, 0x48, 0x44, 0x52,
  0x00, 0x00, 0x01, 0x2c, 0x00, 0x00, 0x00, 0x64, 0x00, 0x00, 0x00, 0x64,
]);

const espImage = () => {
  const image = new Uint8Array(24);
  image[0] = APP_MAGIC;
  return image;
};

const partitionTable = () => {
  const table = new Uint8Array(32);
  table[0] = 0xaa;
  table[1] = 0x50;
  return table;
};

/** A project the way tools/kicad_to_velxio.py writes it. */
const writeProject = Effect.fn("test.writeProject")(function* (dir: string) {
  const fs = yield* FileSystem.FileSystem;
  yield* fs.makeDirectory(`${dir}/firmware/blink/build`, { recursive: true });
  yield* fs.writeFile(
    `${dir}/velxio.toml`,
    new TextEncoder().encode(
      [
        "[velxio]",
        'version = 1',
        'board = "esp32"',
        'firmware = "firmware/blink/build/firmware.merged.bin"',
        'diagram = "diagram.json"',
        'scenario = "scenario.yaml"',
        "",
      ].join("\n"),
    ),
  );
  yield* fs.writeFile(
    `${dir}/scenario.yaml`,
    new TextEncoder().encode(
      [
        "steps:",
        "  - wait-serial: READY",
        "  - take-screenshot:",
        "      part-id: tft",
        "      save-to: shots/tft.png",
        "",
      ].join("\n"),
    ),
  );
});

interface FakeOptions {
  readonly compileExitCode?: number;
  readonly runExitCode?: number;
  readonly serial?: string;
  readonly screenshot?: Uint8Array;
}

const fakeRunner = Effect.fn("test.fakeRunner")(function* (options: FakeOptions) {
  const fs = yield* FileSystem.FileSystem;
  const calls: string[][] = [];
  const runner = ProcessRunner.ProcessRunner.of({
    run: (input) =>
      Effect.gen(function* () {
        calls.push(input.args.slice());
        if (input.command === "arduino-cli") {
          if (options.compileExitCode !== undefined && options.compileExitCode !== 0) {
            return {
              stdout: "",
              stderr: "sketch.ino:3:5: error: no member named 'nope'",
              code: 1,
              timedOut: false,
              stdoutTruncated: false,
              stderrTruncated: false,
              stdoutInvalidUtf8: false,
              stderrInvalidUtf8: false,
            };
          }
          const outputDir = input.args[input.args.indexOf("--output-dir") + 1]!;
          yield* fs.makeDirectory(outputDir, { recursive: true });
          yield* fs.writeFile(`${outputDir}/blink.bin`, espImage());
          yield* fs.writeFile(`${outputDir}/blink.bootloader.bin`, espImage());
          yield* fs.writeFile(`${outputDir}/blink.partitions.bin`, partitionTable());
          return {
            stdout: "Used library Adafruit_GFX",
            stderr: "",
            code: 0,
            timedOut: false,
            stdoutTruncated: false,
            stderrTruncated: false,
            stdoutInvalidUtf8: false,
            stderrInvalidUtf8: false,
          };
        }
        const serialLog = input.args[input.args.indexOf("--serial-log-file") + 1]!;
        yield* fs.makeDirectory(serialLog.slice(0, serialLog.lastIndexOf("/")), { recursive: true });
        yield* fs.writeFile(serialLog, new TextEncoder().encode(options.serial ?? "READY\n"));
        if (options.screenshot !== undefined) {
          const projectDir = input.args[input.args.length - 1]!;
          yield* fs.makeDirectory(`${projectDir}/shots`, { recursive: true });
          yield* fs.writeFile(`${projectDir}/shots/tft.png`, options.screenshot);
        }
        return {
          stdout: "ok   wait-serial \"READY\" at 0.004 s\nPASS in 0.60 s simulated",
          stderr: "",
          code: options.runExitCode ?? 0,
          timedOut: false,
          stdoutTruncated: false,
          stderrTruncated: false,
          stdoutInvalidUtf8: false,
          stderrInvalidUtf8: false,
        };
      }),
  });
  return { runner, calls };
});

/** The service under test, with the fake process runner it shells out with. */
const makeService = Effect.fn("test.makeService")(function* (
  runner: ProcessRunner.ProcessRunner["Service"],
) {
  return yield* Esp32Service.make.pipe(
    Effect.provideService(ProcessRunner.ProcessRunner, runner),
    Effect.provide(Path.layer),
  );
});

const withFileSystem = <A, E>(effect: Effect.Effect<A, E, FileSystem.FileSystem>) =>
  effect.pipe(Effect.provide(NodeFileSystem.layer));

describe("ESP32 service", () => {
  it.effect("compiles a sketch into a merged ESP32 flash image", () =>
    Effect.gen(function* () {
      const fs = yield* FileSystem.FileSystem;
      const dir = yield* fs.makeTempDirectoryScoped();
      yield* writeProject(dir);
      const { runner } = yield* fakeRunner({});

      const service = yield* makeService(runner);
      const result = yield* service.compile({ projectDir: dir });

      expect(result.success).toBe(true);
      expect(result.board).toBe("esp32");
      expect(result.bytes).toBeGreaterThan(0);

      const image = yield* fs.readFile(`${dir}/firmware/blink/build/firmware.merged.bin`);
      expect(image[0x1000]).toBe(APP_MAGIC);
      expect(image[0x8000]).toBe(0xaa);
      expect(image[0x8001]).toBe(0x50);
      expect(image[0x10000]).toBe(APP_MAGIC);
    }).pipe(withFileSystem),
  );

  it.effect("reports the compiler's own error instead of a failure of its own", () =>
    Effect.gen(function* () {
      const fs = yield* FileSystem.FileSystem;
      const dir = yield* fs.makeTempDirectoryScoped();
      yield* writeProject(dir);
      const { runner } = yield* fakeRunner({ compileExitCode: 1 });

      const service = yield* makeService(runner);
      const result = yield* service.compile({ projectDir: dir });

      expect(result.success).toBe(false);
      expect(result.stderr).toContain("no member named 'nope'");
    }).pipe(withFileSystem),
  );

  it.effect("runs the simulation and returns the serial log and the display screenshot", () =>
    Effect.gen(function* () {
      const fs = yield* FileSystem.FileSystem;
      const dir = yield* fs.makeTempDirectoryScoped();
      yield* writeProject(dir);
      const { runner, calls } = yield* fakeRunner({ serial: "READY\nuptime 1s\n", screenshot: PNG_HEADER });

      const service = yield* makeService(runner);
      const result = yield* service.run({ projectDir: dir });

      expect(result.passed).toBe(true);
      expect(result.serial).toBe("READY\nuptime 1s\n");
      expect(result.screenshotPath).toBe(`${dir}/shots/tft.png`);
      const runCall = calls.find((args) => args[0] === "run");
      expect(runCall).toBeDefined();
      expect(runCall?.at(-1)).toBe(dir);
    }).pipe(withFileSystem),
  );

  it.effect("reads the display screenshot as an image", () =>
    Effect.gen(function* () {
      const fs = yield* FileSystem.FileSystem;
      const dir = yield* fs.makeTempDirectoryScoped();
      yield* writeProject(dir);
      const { runner } = yield* fakeRunner({ screenshot: PNG_HEADER });

      const service = yield* makeService(runner);
      const result = yield* service
        .run({ projectDir: dir })
        .pipe(Effect.flatMap(() => service.screenshot({ projectDir: dir })));

      expect(result.screenshot?.mimeType).toBe("image/png");
      expect(result.screenshot?.width).toBe(300);
      expect(result.screenshot?.height).toBe(100);
      expect(result.screenshot?.data).toBe(Buffer.from(PNG_HEADER).toString("base64"));
    }).pipe(withFileSystem),
  );

  it.effect("refuses a directory that is not an ESP32 project", () =>
    Effect.gen(function* () {
      const fs = yield* FileSystem.FileSystem;
      const dir = yield* fs.makeTempDirectoryScoped();
      const { runner } = yield* fakeRunner({});

      const service = yield* makeService(runner);
      const error = yield* service.compile({ projectDir: dir }).pipe(Effect.flip);

      expect(error._tag).toBe("Esp32ToolUnavailableError");
      expect(error.message).toContain("velxio.toml");
    }).pipe(withFileSystem),
  );
});
