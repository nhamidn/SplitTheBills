# Calculation rules v1

This document is normative for Android, Functions, and the future iOS implementation. The
executable examples are in `shared/fixtures/splits-v1.json`.

## Numeric boundary

Wire amounts, weights, basis points, allocations, deltas, and individual balances are JSON
integers in `[-9,007,199,254,740,991, 9,007,199,254,740,991]`; expense, allocation,
contribution, settlement, weight, and percentage inputs are non-negative or positive as
their field requires. Every input and arithmetic result is checked.

Kotlin and TypeScript use `BigInteger`/`bigint` only for internal products, remainders, and
conservation sums. Results are converted back only after safe-range validation. Swift should
use full-width integer division or an arbitrary-precision helper for the same intermediate
operations. Floating-point and decimal-to-binary conversion are forbidden.

Participant IDs used for calculation ordering match `[A-Za-z0-9_-]{1,128}`. This ASCII
restriction makes ascending tie-break order identical on all clients.

## Currency text

`CurrencyUnit` carries both the uppercase three-letter code and an exponent from 0 through
4. Parsing accepts an unsigned plain decimal without separators, exponent notation, signs,
or implicit rounding. Fewer fractional digits are padded; too many are rejected. Formatting
always emits exactly the configured number of fractional digits. The backend will own the
code-to-exponent catalog; clients must not infer exponent 2.

## Allocation

All modes reject empty lists, more than 100 entries, invalid IDs, and duplicate IDs.

- Equal assigns a weight of 1 to every participant.
- Exact accepts non-negative minor amounts whose checked sum equals the total.
- Percentage accepts positive integer basis points whose checked sum is 10,000.
- Weighted accepts positive integer shares whose checked sum remains a safe integer.

For equal, percentage, and weighted modes, for each entry:

```text
product   = totalMinor × entryUnits          // arbitrary-precision intermediate
base      = product / totalUnits             // integer floor
remainder = product % totalUnits
```

After summing bases, leftover units are awarded by descending remainder. Exact remainder
ties use ascending participant ID. Results are returned in ascending participant-ID order,
so input order never affects allocation. The output sum must equal the total exactly.

## Optional foreign-currency receipt

An expense can include `originalAmount: { amountMinor, currency, currencyExponent }` for a
receipt currency different from the group's. The expense's main `amountMinor`, contributions,
allocations, and all balances remain in the group currency: the main amount is the actual bank
charge, including fees supplied by the user. Both totals must be positive safe integers.

When this metadata exists, `EXACT` split entries are prices in the **original currency's minor
units**. Validate that their sum equals `originalAmount.amountMinor`, then allocate the actual
charge proportionally using those unrounded original prices as weights. Preserve zero-price
entries with zero allocations. Apply the same largest-remainder and participant-ID tie rules
described above. Do not round percentages, derive a rounded exchange rate, or individually
round every converted share: those approaches can lose fees or fail to conserve the charge.

`EQUAL`, `PERCENTAGE`, and `WEIGHTED` retain their original dimensionless weights and apply them
directly to the bank charge. Validate against the original total as well, but never convert an
intermediate allocation rounded in the original currency. Currency exponents can differ; for
example, integer JPY receipt prices can apportion a three-decimal KWD charge.

The shared `convertedCases` fixtures include 20/18/25 CHF against 780 MAD (24,762 / 22,286 /
30,952 MAD minor units), zero shares, zero/three-decimal currencies, ties, and safe-integer
boundaries. Displayed percentages are explanatory and rounded independently of calculation.

## Balances and reversal

An expense first validates:

```text
sum(contributions) = sum(allocations) = expense total
```

Its per-participant delta is contributions minus allocations. An external settlement from
participant A to participant B adds its amount to A and subtracts it from B. Applying every
delta must leave the group sum at zero.

An edit reverses every delta from the currently active record before applying the complete
replacement record. Soft deletion performs only the reversal. Settlement edits/deletions
use the same pattern. Zero balance entries may remain as stable projections.

## Suggested repayments

Suggestions require conserved balances. Positive participants are creditors and negative
participants are debtors. On every iteration, select the largest remaining debt and largest
remaining credit; ties use ascending participant ID. Suggest the smaller remaining amount,
update both sides, and repeat until all balances are zero.

This process is deterministic and directionally correct, but the product must not claim that
it globally minimizes transfer count.

## Currency catalog stability

The v1 currency catalog supplies new-record precision to both clients and Functions.
`functions/currencies.json` is the deployment-packaged copy of
`shared/contracts/v1/currencies.json`; the contract suite verifies exact data equality.
Functions use that catalog rather than the host Node/ICU currency defaults, which can
differ (for example COP). Existing groups still use their stored `currencyExponent`;
this change does not migrate or recalculate historical money. Refresh the packaged
backend and client catalogs together when intentionally changing the v1 catalog.
