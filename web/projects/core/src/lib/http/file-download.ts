import { DOCUMENT } from '@angular/common';
import { HttpClient, HttpErrorResponse, type HttpResponse } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { type Observable, firstValueFrom } from 'rxjs';

/** The file name of a `Content-Disposition: attachment; filename="..."` header, or null. */
export function fileNameOf(disposition: string | null): string | null {
  const match = disposition?.match(/filename="([^"]+)"/) ?? disposition?.match(/filename=([^;]+)/);
  const name = match?.[1]?.trim();
  // Only a plain name: never a path.
  return name && !/[\\/]/.test(name) ? name : null;
}

function readText(blob: Blob): Promise<string> {
  if (typeof blob.text === 'function') return blob.text();
  // Older engines (and the test environment) have no Blob.text().
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => resolve(String(reader.result));
    reader.onerror = () => reject(reader.error ?? new Error('unreadable'));
    reader.readAsText(blob);
  });
}

/**
 * A failed download carries the API's JSON error envelope as a Blob, because the request asked for one. This gives it back as text,
 * which `toApiError` reads like any other error.
 */
export async function withTextBody(error: unknown): Promise<unknown> {
  if (!(error instanceof HttpErrorResponse) || !(error.error instanceof Blob)) return error;
  const text = await readText(error.error);
  return new HttpErrorResponse({
    error: text,
    headers: error.headers,
    status: error.status,
    statusText: error.statusText,
    url: error.url ?? undefined
  });
}

/**
 * Downloads the file representation of an endpoint: the same `GET` the generated client makes, asked with another `Accept`
 * (`text/csv` for a report, backend/API_CONVENTIONS.md section 10). The generated client only knows the JSON representation, so this
 * is the one place a path is written by hand, and it must be the path of a generated operation. The request goes through the
 * same interceptors (session renewal, CSRF). A failure is thrown as the error `toApiError` understands.
 */
@Injectable({ providedIn: 'root' })
export class FileDownload {
  private readonly http = inject(HttpClient);
  private readonly document = inject(DOCUMENT);

  /** A repeatable query parameter (the audit log's severities, UC-AUD-003) is given as an array. */
  async get(
    url: string,
    query: Record<string, string | number | readonly (string | number)[]>,
    accept: string,
    fallbackName: string
  ): Promise<void> {
    await this.deliver(
      this.http.get(url, { params: query, headers: { Accept: accept }, responseType: 'blob', observe: 'response' }),
      fallbackName
    );
  }

  /**
   * The file an operation answers to a `POST` whose body says what to write (the association's simulated plan as XLSX, UC-ASO-031):
   * the same path rule as [get], the body is the operation's own request body.
   */
  async post(url: string, query: Record<string, string | number>, body: unknown, accept: string, fallbackName: string): Promise<void> {
    await this.deliver(
      this.http.post(url, body, { params: query, headers: { Accept: accept }, responseType: 'blob', observe: 'response' }),
      fallbackName
    );
  }

  private async deliver(request: Observable<HttpResponse<Blob>>, fallbackName: string): Promise<void> {
    let response;
    try {
      response = await firstValueFrom(request);
    } catch (error) {
      throw await withTextBody(error);
    }
    if (!response.body) return;
    const href = URL.createObjectURL(response.body);
    const link = this.document.createElement('a');
    link.href = href;
    link.download = fileNameOf(response.headers.get('Content-Disposition')) ?? fallbackName;
    link.click();
    // The browser has taken the file by the next task; the address is then released.
    setTimeout(() => URL.revokeObjectURL(href), 1000);
  }
}
