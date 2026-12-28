import { HttpClient } from "@angular/common/http";
import { Injectable, inject } from "@angular/core";
import { Observable } from "rxjs";

export type ExecutionStatus =
  | "SUCCESS"
  | "COMPILE_ERROR"
  | "RUNTIME_ERROR"
  | "TIMEOUT"
  | "MEMORY_LIMIT"
  | "OUTPUT_LIMIT"
  | "INTERNAL_ERROR";

export interface ExecutionResponse {
  status: ExecutionStatus;
  stdout: string;
  stderr: string;
  truncated: boolean;
  codeHash: string;
  traceId: string | null;
  timings: {
    compileMs: number | null;
    executeMs: number | null;
    ipfsMs: number | null;
  };
  ipfs: { cid: string; url: string } | null;
  warning: string | null;
}

@Injectable({ providedIn: "root" })
export class ExecutionService {
  private readonly http = inject(HttpClient);

  run(language: string, source: string): Observable<ExecutionResponse> {
    return this.http.post<ExecutionResponse>("/api/v1/executions", {
      language,
      source,
    });
  }
}
