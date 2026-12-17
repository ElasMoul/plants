import { TestBed } from "@angular/core/testing";
import { HttpErrorResponse } from "@angular/common/http";
import { ActivatedRoute, provideRouter } from "@angular/router";
import { of, throwError } from "rxjs";
import { FR } from "../../shared/i18n/fr";
import { AdminComponent } from "./admin.component";
import { AdminService } from "./admin.service";

// Node globals are not in the browser-typed tsconfig; the template is read as text.
declare const require: (m: string) => { readFileSync(p: string, e: string): string };
declare const __dirname: string;
const html: string = require("fs").readFileSync(`${__dirname}/admin.component.html`, "utf8");

function render(raiseTestError: jest.Mock, view = "overview") {
  const service = {
    access: () => of({ userId: 1, name: "Alex", administrator: true }),
    overview: () =>
      of({
        totals: { users: 1, activeUsers: 1, newUsers: 0, plants: 1, species: 1, treatments: 0 },
        scans: [],
        refreshedAt: "2026-12-16T10:00:00Z",
      }),
    activity: () => of({ content: [], totalElements: 0, totalPages: 0, number: 0 }),
    verdictCounts: () => of({ right: 0, wrong: 0, unsure: 0 }),
    users: () => of({ content: [], totalElements: 0, totalPages: 0, number: 0 }),
    models: () => of({ content: [], totalElements: 0, totalPages: 0, number: 0 }),
    raiseTestError,
  };
  TestBed.configureTestingModule({
    imports: [AdminComponent],
    providers: [
      provideRouter([]),
      { provide: AdminService, useValue: service },
      {
        provide: ActivatedRoute,
        useValue: { snapshot: { data: { view }, paramMap: new Map() }, queryParamMap: of(new Map()) },
      },
    ],
  });
  const fixture = TestBed.createComponent(AdminComponent);
  fixture.detectChanges();
  const root = fixture.nativeElement as HTMLElement;
  const q = (id: string) => root.querySelector<HTMLButtonElement>(`[data-testid="${id}"]`);
  return { fixture, root, q };
}

function failure(status: number, body: unknown) {
  return throwError(() => new HttpErrorResponse({ status, error: body }));
}

describe("admin diagnostic test error", () => {
  it("shows the button on the overview", () => {
    const { q } = render(jest.fn());
    expect(q("diagnostic-raise")?.textContent).toContain("Raise test error");
  });

  it("is not rendered on the other admin pages", () => {
    for (const view of ["users", "ai", "activity"]) {
      TestBed.resetTestingModule();
      const { q } = render(jest.fn(), view);
      expect(q("diagnostic-raise")).toBeNull();
    }
  });

  it("opens the confirm on the first click without calling the server", () => {
    const raise = jest.fn();
    const { fixture, q } = render(raise);
    q("diagnostic-raise")!.click();
    fixture.detectChanges();
    expect(q("diagnostic-confirm")).not.toBeNull();
    expect(q("diagnostic-raise")).toBeNull();
    expect(raise).not.toHaveBeenCalled();
  });

  it("cancel closes the confirm and makes no call", () => {
    const raise = jest.fn();
    const { fixture, q } = render(raise);
    q("diagnostic-raise")!.click();
    fixture.detectChanges();
    q("diagnostic-cancel")!.click();
    fixture.detectChanges();
    expect(q("diagnostic-confirm")).toBeNull();
    expect(q("diagnostic-raise")).not.toBeNull();
    expect(raise).not.toHaveBeenCalled();
  });

  it("confirm calls the service once and shows the returned id and message", () => {
    const raise = jest
      .fn()
      .mockReturnValue(
        failure(500, {
          success: false,
          errorCode: 500,
          correlationId: "corr-123",
          message: "Diagnostic test error manual at 2026-12-16T10:00:00Z",
        }),
      );
    const { fixture, q } = render(raise);
    q("diagnostic-raise")!.click();
    fixture.detectChanges();
    q("diagnostic-confirm")!.click();
    fixture.detectChanges();
    expect(raise).toHaveBeenCalledTimes(1);
    expect(q("diagnostic-id")?.textContent).toBe("corr-123");
    expect(q("diagnostic-message")?.textContent).toContain(
      "Diagnostic test error manual at 2026-12-16T10:00:00Z",
    );
    expect(q("diagnostic-confirm")).toBeNull();
  });

  it("shows a rate-limit answer without crashing", () => {
    const raise = jest
      .fn()
      .mockReturnValue(
        failure(429, { success: false, errorCode: 429, message: "Too many diagnostic test errors" }),
      );
    const { fixture, q } = render(raise);
    q("diagnostic-raise")!.click();
    fixture.detectChanges();
    q("diagnostic-confirm")!.click();
    fixture.detectChanges();
    expect(q("diagnostic-message")?.textContent).toContain("Too many diagnostic test errors");
    expect(q("diagnostic-id")?.textContent).toBe("—");
    expect(q("diagnostic-raise")).not.toBeNull();
  });
});

describe("admin diagnostics template", () => {
  const start = html.indexOf('data-testid="diagnostic-test-error"');
  const card = html.slice(start, html.indexOf("</article>", start));

  it.each([
    "Diagnostics",
    "Check error reporting",
    "Raises a labelled test error on the server, to confirm that errors reach monitoring and alerts. No data is changed.",
    "Raise test error",
    "Raising…",
    "Raise a test error?",
    "The server will log one error and answer with HTTP 500. Alerts may fire.",
    "Confirm",
    "Cancel",
    "Error id",
  ])("routes %s through the t pipe with a French entry", (key) => {
    expect(card).toContain(`"${key}" | t`);
    expect(FR[key]).toBeTruthy();
  });
});
