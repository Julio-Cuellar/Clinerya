import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import * as api from "./api";
import { ApiClientError, getFriendlyError, sessionStore } from "./api";

function response(status: number, payload: unknown = {}) {
  return new Response(status === 204 ? null : JSON.stringify(payload), {
    status,
    headers: { "Content-Type": "application/json" }
  });
}

function memoryStorage(): Storage {
  const values = new Map<string, string>();
  return {
    get length() { return values.size; },
    clear: () => values.clear(),
    getItem: (key) => values.get(key) ?? null,
    key: (index) => [...values.keys()][index] ?? null,
    removeItem: (key) => values.delete(key),
    setItem: (key, value) => values.set(key, String(value))
  };
}

describe("sessionStore and shared request handling", () => {
  beforeEach(() => {
    vi.stubGlobal("localStorage", memoryStorage());
  });

  afterEach(() => vi.unstubAllGlobals());

  it("stores and clears the access token and user profile", () => {
    sessionStore.setTokens({ token: "access-token" });
    sessionStore.setUser({ id: "user-1", email: "a@example.test", fullName: "Ana" } as never);

    expect(sessionStore.getAccessToken()).toBe("access-token");
    expect(sessionStore.getUser()).toMatchObject({ id: "user-1", fullName: "Ana" });
    sessionStore.clear();
    expect(sessionStore.getAccessToken()).toBeNull();
    expect(sessionStore.getUser()).toBeNull();
  });

  it("adds JSON, credentials and bearer headers and handles an empty 204 response", async () => {
    sessionStore.setTokens({ token: "secret-token" });
    const fetchMock = vi.fn().mockResolvedValueOnce(response(204));
    vi.stubGlobal("fetch", fetchMock);

    await expect(api.authApi.logout()).resolves.toBeUndefined();
    const [url, init] = fetchMock.mock.calls[0];
    const headers = new Headers(init?.headers);
    expect(url).toBe("/api/v1/auth/logout");
    expect(init?.credentials).toBe("include");
    expect(headers.get("Content-Type")).toBe("application/json");
    expect(headers.get("Authorization")).toBe("Bearer secret-token");
  });

  it("refreshes once after a 401 and retries the original request with the new token", async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(response(401, { message: "expired" }))
      .mockResolvedValueOnce(response(200, { token: "fresh-token" }))
      .mockResolvedValueOnce(response(200, [{ id: "clinic-1" }]));
    vi.stubGlobal("fetch", fetchMock);

    await expect(api.clinicsApi.list()).resolves.toEqual([{ id: "clinic-1" }]);
    expect(fetchMock).toHaveBeenCalledTimes(3);
    expect(fetchMock.mock.calls.map(([url]) => url)).toEqual([
      "/api/v1/clinics",
      "/api/v1/auth/refresh",
      "/api/v1/clinics"
    ]);
    expect(sessionStore.getAccessToken()).toBe("fresh-token");
    expect(new Headers(fetchMock.mock.calls[2][1]?.headers).get("Authorization")).toBe("Bearer fresh-token");
  });

  it("clears session when refresh fails and preserves server error details", async () => {
    sessionStore.setTokens({ token: "expired-token" });
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(response(401, { message: "expired" }))
      .mockResolvedValueOnce(response(400, { message: "refresh rejected" }));
    vi.stubGlobal("fetch", fetchMock);

    await expect(api.clinicsApi.list()).rejects.toMatchObject({
      name: "ApiClientError",
      status: 401,
      message: "expired"
    });
    expect(sessionStore.getAccessToken()).toBeNull();
    expect(fetchMock).toHaveBeenCalledTimes(2);
  });

  it("keeps the plan error code and details from 409 responses", async () => {
    sessionStore.setTokens({ token: "token" });
    const fetchMock = vi.fn().mockResolvedValueOnce(response(409, {
      message: "Tu plan no incluye este permiso.",
      code: "PLAN_FEATURE_NOT_INCLUDED",
      requiredPlan: "PRO"
    }));
    vi.stubGlobal("fetch", fetchMock);

    await expect(api.planApi.clinicPlan("clinic-1")).rejects.toMatchObject({
      name: "ApiClientError",
      status: 409,
      code: "PLAN_FEATURE_NOT_INCLUDED",
      details: expect.objectContaining({ requiredPlan: "PRO" })
    });
  });

  it("uses a stable fallback for non-JSON and unknown errors", async () => {
    const fetchMock = vi.fn().mockResolvedValueOnce(new Response("not json", { status: 500 }));
    vi.stubGlobal("fetch", fetchMock);

    await expect(api.clinicsApi.list()).rejects.toEqual(expect.objectContaining({
      name: "ApiClientError",
      status: 500,
      message: "No se pudo completar la solicitud."
    }));
    expect(getFriendlyError(new Error("network down"))).toBe("Ocurrió un error inesperado.");
    expect(getFriendlyError(new ApiClientError("DataIntegrityViolationException: phone", 400)))
      .toBe("El teléfono es obligatorio.");
    expect(getFriendlyError(new ApiClientError("Otro error", 422))).toBe("Otro error");
  });

  it("routes every exported API method through the shared HTTP adapter", async () => {
    const fetchMock = vi.fn().mockImplementation(async () => response(200, {}));
    vi.stubGlobal("fetch", fetchMock);
    let methodCount = 0;

    for (const [groupName, group] of Object.entries(api)) {
      if (!groupName.endsWith("Api") || !group || typeof group !== "object") continue;
      for (const method of Object.values(group)) {
        if (typeof method !== "function") continue;
        methodCount += 1;
        const args = Array.from({ length: method.length }, (_, index) =>
          index === 1 ? {} : "test-value"
        );
        await (method as (...args: unknown[]) => Promise<unknown>)(...args);
      }
    }

    expect(methodCount).toBeGreaterThan(100);
    expect(fetchMock.mock.calls.length).toBeGreaterThanOrEqual(methodCount);
  });

  it("uses the clinic-scoped Pey settings contract for each request", async () => {
    const fetchMock = vi.fn().mockImplementation(async () => response(200, {}));
    vi.stubGlobal("fetch", fetchMock);
    const clinicId = "clinic-test";
    const base = "/api/v1/clinics/clinic-test/payments/pey/settings";
    const credentials = { webhookSecret: "whsec_dGVzdA==" };
    const account = { cashBankAccountId: "00000000-0000-4000-8000-000000000001", active: false };
    await api.peySettingsApi.get(clinicId);
    await api.peySettingsApi.updateCredentials(clinicId, credentials);
    await api.peySettingsApi.updateAccount(clinicId, account);
    await api.peySettingsApi.removeSecret(clinicId, "WEBHOOK_SECRET");
    await api.peySettingsApi.rotateWebhookKey(clinicId);
    await api.peySettingsApi.testConnection(clinicId);
    await api.peySettingsApi.listBankAccounts(clinicId);
    expect(fetchMock.mock.calls.map(([url, init]) => [url, init.method ?? "GET", init.body])).toEqual([
      [base, "GET", undefined],
      [`${base}/credentials`, "PUT", JSON.stringify(credentials)],
      [`${base}/account`, "PUT", JSON.stringify(account)],
      [`${base}/secrets/WEBHOOK_SECRET`, "DELETE", undefined],
      [`${base}/webhook-key`, "POST", undefined],
      [`${base}/test-connection`, "POST", undefined],
      [`${base}/bank-accounts`, "GET", undefined]
    ]);
  });

  it("sends resend requests with their idempotency key and reads the action status", async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(response(202, { actionId: "action-1", status: "REQUESTED" }))
      .mockResolvedValueOnce(response(200, {
        actionId: "action-1", kind: "RESEND_QR", status: "COMPLETED", outcomeCode: "ENQUEUED",
        createdAt: "2026-12-13T10:00:00Z", updatedAt: "2026-12-13T10:00:05Z"
      }));
    vi.stubGlobal("fetch", fetchMock);

    await expect(api.digitalPaymentsApi.resendQr("clinic/1", "intent 1", { confirmedAmountCents: 12550 }, "key-test-1"))
      .resolves.toMatchObject({ actionId: "action-1", status: "REQUESTED" });
    await expect(api.digitalPaymentsApi.actionStatus("clinic/1", "intent 1", "action/1"))
      .resolves.toMatchObject({ actionId: "action-1", outcomeCode: "ENQUEUED" });

    expect(fetchMock.mock.calls.map(([url, init]) => [url, init?.method ?? "GET"])).toEqual([
      ["/api/v1/clinics/clinic%2F1/payments/digital/intent%201/actions/resend-qr", "POST"],
      ["/api/v1/clinics/clinic%2F1/payments/digital/intent%201/actions/action%2F1", "GET"]
    ]);
    expect(new Headers(fetchMock.mock.calls[0][1]?.headers).get("Idempotency-Key")).toBe("key-test-1");
    expect(fetchMock.mock.calls[0][1]?.body).toBe(JSON.stringify({ confirmedAmountCents: 12550 }));
  });
});
