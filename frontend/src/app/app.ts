import { Welcome, PlaygroundNavigation } from './welcome';
import { HttpErrorResponse } from "@angular/common/http";
import { Component, computed, inject, signal } from "@angular/core";
import { CodeEditor } from "./code-editor";
import { LanguagePicker } from "./language-picker";
import { languages } from "./languages";
import {
  ExecutionResponse,
  ExecutionService,
  ExecutionStatus,
} from "./execution";

const VERDICTS: Record<ExecutionStatus, string> = {
  SUCCESS: "Ran successfully",
  COMPILE_ERROR: "Did not compile",
  RUNTIME_ERROR: "Crashed while running",
  TIMEOUT: "Stopped at the time limit",
  MEMORY_LIMIT: "Stopped at the memory limit",
  OUTPUT_LIMIT: "Stopped at the output limit",
  INTERNAL_ERROR: "The server could not run this",
};

interface Bar {
  name: string;
  kind: "compile" | "execute" | "publish";
  leftPct: number;
  widthPct: number;
  ms: number;
  failed: boolean;
}

@Component({
  selector: "app-root",
  imports: [Welcome, CodeEditor, LanguagePicker],
  templateUrl: "./app.html",
})
export class App {
  protected readonly nav = inject(PlaygroundNavigation);
  private readonly executions = inject(ExecutionService);

  protected readonly dark = signal(localStorage.getItem("theme") !== "light");
  protected readonly expanded = signal<"editor" | "output" | null>(null);
  protected readonly position = signal("Ln 1, Col 1");
  protected readonly shortcut = navigator.platform.includes("Mac")
    ? "⌘"
    : "Ctrl";
  protected readonly sourceCopied = signal(false);

  protected toggleTheme() {
    this.dark.update((value) => !value);
    localStorage.setItem("theme", this.dark() ? "dark" : "light");
  }

  protected async copySource() {
    try {
      await navigator.clipboard.writeText(this.source());
      this.sourceCopied.set(true);
      setTimeout(() => this.sourceCopied.set(false), 1600);
    } catch {
      window.alert(
        "Clipboard unavailable. Select the code and copy it manually.",
      );
    }
  }

  protected clear() {
    this.result.set(null);
    this.requestError.set(null);
  }

  protected readonly language = signal(languages[0]);
  protected readonly source = signal(languages[0].source);
  private readonly drafts = new Map<string, string>();

  protected selectLanguage(id: string) {
    const next = languages.find((lang) => lang.id === id);
    if (!next || this.running() || this.language() === next) return;
    this.drafts.set(this.language().id, this.source());
    this.language.set(next);
    this.source.set(this.drafts.get(id) ?? next.source);
    this.position.set("Ln 1, Col 1");
    this.clear();
  }
  protected readonly running = signal(false);
  protected readonly result = signal<ExecutionResponse | null>(null);
  protected readonly requestError = signal<string | null>(null);
  protected readonly copied = signal("");
  private copyTimer?: ReturnType<typeof setTimeout>;
  protected readonly timeline = signal(false);
  protected readonly totalMs = computed(() =>
    this.bars().reduce((sum, phase) => sum + phase.ms, 0),
  );

  protected readonly verdict = computed(() => {
    const r = this.result();
    return r ? VERDICTS[r.status] : "";
  });

  /** Phase bars on one shared time axis, like a trace waterfall. */
  protected readonly bars = computed<Bar[]>(() => {
    const r = this.result();
    if (!r) {
      return [];
    }
    const compile = r.timings.compileMs;
    const execute = r.timings.executeMs;
    const share = r.timings.ipfsMs;
    const total = Math.max((compile ?? 0) + (execute ?? 0) + (share ?? 0), 1);
    const bars: Bar[] = [];
    if (compile !== null) {
      bars.push({
        name: "Compile",
        kind: "compile",
        leftPct: 0,
        widthPct: (compile / total) * 100,
        ms: compile,
        failed: r.status === "COMPILE_ERROR",
      });
    }
    if (execute !== null) {
      bars.push({
        name: "Run",
        kind: "execute",
        leftPct: ((compile ?? 0) / total) * 100,
        widthPct: (execute / total) * 100,
        ms: execute,
        failed: r.status !== "SUCCESS",
      });
    }
    if (share !== null) {
      bars.push({
        name: "Share",
        kind: "publish",
        leftPct: (((compile ?? 0) + (execute ?? 0)) / total) * 100,
        widthPct: (share / total) * 100,
        ms: share,
        failed: r.ipfs === null,
      });
    }
    return bars;
  });

  protected run(): void {
    if (this.running()) {
      return;
    }
    this.expanded.set(null);
    this.running.set(true);
    this.result.set(null);
    this.requestError.set(null);
    this.copied.set("");
    this.executions.run(this.language().id, this.source()).subscribe({
      next: (r) => {
        this.result.set(r);
        this.running.set(false);
      },
      error: (e: HttpErrorResponse) => {
        this.requestError.set(this.describe(e));
        this.running.set(false);
      },
    });
  }

  protected async copy(kind: string, value: string) {
    try {
      await navigator.clipboard.writeText(value);
      clearTimeout(this.copyTimer);
      this.copied.set(kind);
      this.copyTimer = setTimeout(() => this.copied.set(""), 1800);
    } catch {
      window.prompt("Copy this value manually", value);
    }
  }

  private describe(e: HttpErrorResponse): string {
    const detail = typeof e.error?.detail === "string" ? e.error.detail : null;
    switch (e.status) {
      case 0:
        return "The backend is not reachable. Check that it is running, then press Run again.";
      case 400:
        return detail
          ? `The request was rejected: ${detail}.`
          : "The request was rejected.";
      case 413:
        return "This code is too large to run. Shorten it and press Run again.";
      case 429:
        return "The playground is busy. Wait a moment and press Run again.";
      default:
        return `The backend answered with HTTP ${e.status}. Press Run to try again.`;
    }
  }
}
