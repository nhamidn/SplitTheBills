import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { afterEach, describe, test } from "node:test";
import { API_VERSION, getApiInfo } from "./contracts.js";
import { currencyMetadata } from "./backend/currency.js";
import { validatedGroupType } from "./backend/groups.js";
import { parseExpense } from "./backend/expenses.js";

test("group types are backward compatible and reject unsupported values", () => {
  assert.equal(validatedGroupType(undefined), "OTHER");
  for (const value of ["TRIP", "HOME", "FRIENDS", "COUPLE", "OTHER"]) assert.equal(validatedGroupType(value), value);
  for (const value of [null, 5, "trip", "WORK", ""]) assert.throws(() => validatedGroupType(value));
});

test("every currency offered by the client is accepted by the backend", () => {
  const catalog = JSON.parse(readFileSync(
    new URL("../../shared/contracts/v1/currencies.json", import.meta.url), "utf8",
  )) as { apiVersion: string; codes: string[]; exponents: Record<string, number> };
  assert.equal(catalog.apiVersion, API_VERSION);
  const packaged = JSON.parse(readFileSync(new URL("../currencies.json", import.meta.url), "utf8"));
  assert.deepEqual(packaged, catalog, "Deploy the same currency catalog as both mobile clients");
  assert.equal(new Set(catalog.codes).size, catalog.codes.length);
  assert.equal(currencyMetadata("COP").exponent, catalog.exponents.COP);
  assert.throws(() => currencyMetadata("XYZ"));
  for (const code of catalog.codes) {
    assert.equal(currencyMetadata(code).code, code);
    assert.equal(currencyMetadata(code).exponent, catalog.exponents[code], code);
  }
});

test("foreign receipt input is optional, validated, and calculated authoritatively", () => {
  const ordinary = {
    title: "Lunch", amountMinor: 78000, currency: "MAD",
    contributions: [{ participantId: "p-a", amountMinor: 78000 }],
    split: { mode: "EQUAL", entries: [{ participantId: "p-a" }, { participantId: "p-b" }, { participantId: "p-c" }] },
    date: "2026-12-03", category: "FOOD",
  };
  assert.equal(parseExpense(ordinary).originalAmount, null);
  assert.deepEqual(parseExpense({ ...ordinary, originalAmount: null }), parseExpense(ordinary));
  const foreign = { ...ordinary,
    originalAmount: { amountMinor: 6300, currency: "CHF", currencyExponent: 2 },
    split: { mode: "EXACT", entries: [
      { participantId: "p-a", amountMinor: 2000 }, { participantId: "p-b", amountMinor: 1800 }, { participantId: "p-c", amountMinor: 2500 },
    ] },
  };
  const parsed = parseExpense(foreign);
  assert.deepEqual(parsed.originalAmount, foreign.originalAmount);
  assert.deepEqual(parsed.allocations.map((entry) => entry.amountMinor), [24762, 22286, 30952]);
  for (const originalAmount of [
    { ...foreign.originalAmount, amountMinor: 0 },
    { ...foreign.originalAmount, amountMinor: 6301 },
    { ...foreign.originalAmount, amountMinor: 63.5 },
    { ...foreign.originalAmount, currency: "MAD" },
    { ...foreign.originalAmount, currency: "ZZZ" },
    { ...foreign.originalAmount, currencyExponent: 3 },
    { ...foreign.originalAmount, exchangeRate: 12.38 },
    { currency: "CHF", amountMinor: 6300 },
  ]) assert.throws(() => parseExpense({ ...foreign, originalAmount }),
    (error: unknown) => (error as { details?: { errorCode?: string } }).details?.errorCode === "INVALID_ARGUMENT");
  assert.throws(() => parseExpense({ ...foreign, amountMinor: 0 }));
  assert.throws(() => parseExpense({ ...foreign, contributions: [{ participantId: "p-a", amountMinor: 6300 }] }));
});

describe("API info", () => {
  afterEach(() => {
    delete process.env.FUNCTIONS_EMULATOR;
  });

  test("returns the v1 compatibility boundary", () => {
    const response = getApiInfo();
    assert.equal(response.apiVersion, API_VERSION);
    assert.equal(response.minimumClientApiVersion, "v1");
  });

  test("reports emulator environment without project details", () => {
    process.env.FUNCTIONS_EMULATOR = "true";
    assert.deepEqual(getApiInfo(), {
      apiVersion: "v1",
      minimumClientApiVersion: "v1",
      environment: "emulator",
    });
  });
});
