import { readFileSync } from "node:fs";
import { appError } from "./errors.js";

export interface CurrencyMetadata {
  code: string;
  exponent: number;
}

// This snapshot ships inside the Functions deployment. The contract test requires
// identical data to shared/contracts/v1/currencies.json. Runtime ICU updates
// must not silently change the precision both mobile clients were given.
const catalog = JSON.parse(readFileSync(new URL("../../currencies.json", import.meta.url), "utf8")) as {
  codes: string[];
  exponents: Record<string, number>;
};
const currencies = new Map(catalog.codes.map((code) => {
  const exponent = catalog.exponents[code];
  if (!Number.isInteger(exponent) || exponent === undefined || exponent < 0 || exponent > 4) {
    throw new Error(`Invalid packaged currency exponent: ${code}`);
  }
  return [code, exponent] as const;
}));

/** New records use contract precision; existing groups retain their stored exponent. */
export function currencyMetadata(code: string): CurrencyMetadata {
  const exponent = currencies.get(code);
  if (exponent === undefined) {
    appError("invalid-argument", "INVALID_ARGUMENT", "Unsupported ISO currency code.", { fields: ["currency"] });
  }
  return { code, exponent };
}
