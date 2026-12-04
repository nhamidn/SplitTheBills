# Split the Bills — iOS implementation guide

This is the product, design, calculation, and backend specification for building the native
iOS version of **Split the Bills**. The product promise is **“Clear shares, calmer plans.”**
The app helps people share expenses for trips, homes, friends, couples, and other plans.

**Implementation baseline:** Android and Firebase code at commit `be75454`, reviewed on
2026-12-03, including optional foreign-receipt/actual-bank-charge splitting. This repository
does not yet contain an iOS application, Xcode project, Apple bundle identifier, or pinned
Apple SDK dependencies. Swift architecture and platform mappings below are implementation
guidance; the described Android behaviors and backend contracts already exist.

The existing [README.md](README.md) remains the Android/backend setup guide. This document
is a separate handoff for an iOS developer or coding agent. When implementing, keep the
wire contract, money rules, and permissions identical across platforms.

## Contents

1. [Product scope and feature inventory](#product-scope-and-feature-inventory)
2. [Navigation and screen behavior](#navigation-and-screen-behavior)
3. [Design system and color palettes](#design-system-and-color-palettes)
4. [Money, splits, and balances](#money-splits-and-balances)
5. [Foreign receipts and actual bank charges](#foreign-receipts-and-actual-bank-charges)
6. [Architecture and local persistence](#architecture-and-local-persistence)
7. [Firebase setup for iOS](#firebase-setup-for-ios)
8. [Callable API reference](#callable-api-reference)
9. [Firestore data and listeners](#firestore-data-and-listeners)
10. [Permissions, validation, and errors](#permissions-validation-and-errors)
11. [Localization and accessibility](#localization-and-accessibility)
12. [Local development and demo accounts](#local-development-and-demo-accounts)
13. [iOS acceptance checklist](#ios-acceptance-checklist)
14. [Source map and delivery decisions](#source-map-and-delivery-decisions)

## Product scope and feature inventory

### Features to reproduce

| Area | Implemented behavior to reproduce on iOS |
| --- | --- |
| Authentication | Email/password account creation and sign-in, password reset, Google sign-in after provider configuration, persistent auth state, sign-out. |
| Home | Personal balance per group currency, separate money owed to you and money you owe, currency switching, groups, recent expenses/repayments, search, notifications, remind, settle up, add expense. |
| Groups | Create, list, search, filter by type/active/archive status, sort by name or latest activity, open live group details. |
| Group types | `TRIP`, `HOME`, `FRIENDS`, `COUPLE`, `OTHER`; missing historical type defaults to `OTHER`. |
| Group detail | Group spend, your balance, expense list, balances/repayment plan, members, server activity, group management, CSV export. |
| Participants | Owner-created named participants; people can be included in expenses without having an account. |
| Membership | Signed-in accounts join through invitation token/code; owner explicitly links a member to an existing participant. |
| Invitations | Owner creates bounded-use, expiring codes/links, shares the initial secret, lists safe metadata, revokes invitations; recipients redeem while signed in. |
| Expenses | Title, total, receipt currency, payer, selected participants, equal/exact/percentage/weighted splits, date, category, note, live allocation preview, confirmed saved detail. |
| Foreign expenses | Optional receipt currency, original receipt total, actual charge in group currency, original-price proportional split, explanatory percentages and converted shares. |
| Expense changes | Creator or owner edits or confirms removal; server reverses old effects and applies the replacement, or soft-deletes and reverses the expense. |
| Expense drafts | Account/group/resource-scoped local autosave, process-restart restoration, discard, revision conflict handling, retry identity, original receipt and bank-charge preservation. |
| Repayments | Select a live amount owed to/from you or enter a payment, record partial/full external repayment, show detail, edit, confirm removal. |
| Debt simplification | Choose a combined group repayment plan or preserve counterparties from expenses; both must reconcile to the same balances. |
| Global activity | Cross-group expense/repayment timeline, transaction/date filters, current-month personal-share chart, separate currencies, detail navigation. |
| Notifications | Inbox derived from other members' server activity, unread count, mark all read, navigation to expense/repayment/group. Read watermark is local and scoped by account. |
| Reminders | Select a current debt owed to you, review/edit localized text, invoke the system share sheet. Revalidate when records change. |
| Friends | Membership-derived list of people and shared groups, without contact-book access. Linked accounts combine by UID; unlinked participants stay group-scoped. |
| Export | User-selected UTF-8 CSV destination; expense totals/shares, repayments, dates, categories, notes; consistent quoting and formula neutralization. |
| Group settings | Owner renames/changes type and confirms archive; other members can view. Financial history remains readable after archive. |
| Profile | Auth display name/email, derived group/friend/repayment counts, display-name edit, friends, help, sign-out, deletion. |
| Preferences | System/Light/Dark appearance; System/English/French/Spanish language; default currency; simplify debts; biometric/device-credential lock. |
| App lock | Authenticate using the system, protect content while locked/inactive, relock after backgrounding; authenticate before enabling or disabling lock. |
| Account deletion | Typed confirmation, transfer every owned group to another existing member, server-first deletion/anonymization, then local account cleanup. |
| Reliability | Loading, empty, incomplete loading, error/retry, cached/offline, saving, confirmed, restored draft, stale conflict, and destructive confirmation states. |

### Scope boundaries

The current app records shared obligations and payments; it does not move money. Bank/card
charges are entered manually. Notifications are an in-app activity inbox, not an implemented
APNs/FCM delivery service. Reminders are user-reviewed shares, not scheduled or automatically
sent messages. Friends come from groups, not a separate friend-request backend.

There is currently no bank connection, market exchange-rate service, receipt OCR/photo
storage, multi-payer expense entry, recurring expense scheduler, group currency-change API,
general participant rename/removal API, group-leave API, or unarchive API. Sign in with Apple
has not been implemented. Treat these as separate additions rather than assuming the existing
backend supports them. The contribution-array format allows future multi-payer work, but
current expense validation requires exactly one positive payer contribution.

## Navigation and screen behavior

### App shell

Use four primary destinations: **Home**, **Groups**, **Activity**, and **Profile**. Preserve
the selected destination when entering nested flows. Present authentication before protected
content, and the app-lock gate before rendering account data when lock is enabled.

```text
Authentication → optional app lock → main tabs
Home / Groups → choose group → add expense → confirmed expense detail
Group → Expenses | Balances | Members | Activity
Group → Manage people → participants, invitations, account links
Group → Settings / CSV export
Home / Balances → Settle up → repayment form → repayment detail
Home / Profile → Notifications | Reminders | Friends | Help
Profile → Preferences | Display name | Sign out | Delete account
Invitation URL / code → authentication if needed → redeem → group
```

Route records using **both group ID and resource ID**. Cancel or replace the old group's
listeners when opening a different group; edits, reminders, and repayment shortcuts must
remain attached to their selected group and its currency.

### Authentication and profile

- Provide Sign in/Create account modes, email/password fields, password reset, and configured
  Google sign-in. Firebase Auth owns account identity; observe auth state instead of storing
  a separate logged-in flag.
- Display name uses Auth metadata. Fallback order is Auth name, current profile-name input,
  email prefix, then a localized “You.” Updating it does not rename or link participants.
- Profile counts are derived from loaded memberships and records. “Settled” counts recorded
  repayments, not a server-maintained lifetime payment total.
- Sign-out cancels account listeners and removes the old user's visible state. Existing local
  drafts remain isolated by owner UID so a different account cannot see them.

### Home, group list, and group detail

- Aggregate the signed-in member's linked participant balance by `(currency, exponent)`.
  Show positive and negative totals separately, then their net; never add MAD, CHF, EUR, etc.
  together. A member without a participant link has no personal share to infer.
- Group filters: All, Active, each group type, Archived. Default sort is name; latest-activity
  sorting uses the latest server activity timestamp.
- Group detail shows total active expense spend and the current participant's balance. Its
  tabs are Expenses, Balances, Members, Activity. Include the payer(s) and unique split
  participants on transaction cards, overlapping initials, and overflow counts.
- Archived groups remain readable. Disable expense/repayment create, edit, and deletion.
  The current API does not reactivate an archived group.

### People and invitations

A **member** is an authenticated account with access to a group. A **participant** is a person
in its financial ledger, whether or not they have an account. Both have opaque IDs; the
participant's display name is not an identifier.

1. Group creation makes the caller the owner, creates their participant, and links the two.
2. The owner adds named participants for the remaining people.
3. The owner creates an invitation with expiry and maximum uses, and shares its returned
   code or HTTPS link through the system share sheet.
4. A signed-in recipient redeems exactly one code or token. A new membership is initially
   unlinked (`participantId: null`).
5. The owner selects that member and the correct active, unlinked participant and confirms
   the link using the current **group revision**.

Do not match accounts to participants by name/email or automatically choose a participant.
Capacity includes places reserved by accepted but unlinked members. On `GROUP_FULL`, add an
available participant place rather than repeatedly retrying the invitation.

The placeholder link is `https://links.example.invalid/invite?token=…`; it is not a production
host. Preserve the token through sign-in, then explicitly redeem it. Configure a real domain,
Apple associated-domain entitlement and `apple-app-site-association` hosting for Universal
Links. Keep manual code entry as a fallback. Deferred linking after installation is not
provided by this backend. See [Firebase/App Link setup](docs/firebase-setup.md).

### Expense editor and detail

Required fields are title, positive total, active payer, at least one active split participant,
valid split values, calendar date, and category. A note is optional. The payer can be excluded
from the split. Participant selection and payer selection are separate controls.

| UI option | Wire mode | User input |
| --- | --- | --- |
| Equally | `EQUAL` | Selected participants only. |
| Custom / Exact | `EXACT` | Amount for every selected person; zero is allowed; sum must match the relevant total. |
| Percent | `PERCENTAGE` | Ordinary percentages such as `33.33`, converted to integer basis points; positive entries totaling exactly 100%. |
| Shares | `WEIGHTED` | Positive whole-number weights such as 1, 2, 3. |
| Original prices, when foreign | `EXACT` plus `originalAmount` | Original receipt-currency price for every selected person. |

Show each person's preview and its total. The split bar reflects allocated proportions;
visual floating-point drawing weights never become money inputs. On switching split mode,
clear the old mode's entry values. Deselecting a person removes their split value.

Allowed category tokens: `FOOD`, `GROCERIES`, `TRANSPORT`, `LODGING`, `ENTERTAINMENT`,
`SHOPPING`, `HEALTH`, `OTHER`. Current Android quick choices show Food, Groceries, Transport,
Lodging, Entertainment, Other; preserve existing Shopping/Health records even though they
are not quick choices. Labels are localized; tokens remain uppercase on the wire.

Saved detail contains title/group/category/date, actual group-currency total, saved/cache/
archive state, involved people, paid-by contributions, confirmed shares and share total,
optional conversion explanation, note, Edit, and Remove. Render the **server allocations**,
not a newly estimated split. Confirm removal and explain its balance reversal.

### Repayments and balances

- Show “gets back,” “owes,” and “even” with signed amounts and text as well as color.
- A settlement records money already paid outside the app. Include distinct active from/to
  participants, positive group-currency amount, date, optional note.
- A live debt can prefill the form. Partial repayments are supported. The backend does not
  cap a repayment at the suggestion amount; larger amounts can create a reversed balance.
- Detail exposes creator/owner edit and confirmed removal, revision conflicts, and retry.
- Simplification changes suggested transfers, never stored expense allocations or balances.
  Validate a plan against current records/balances before offering reminder/payment actions.

### Activity, notifications, search, reminders, and friends

| Screen | Behavior |
| --- | --- |
| Global Activity | Active expense/repayment records sorted by date descending, then stable record key. Filters All/Expenses/Payments; All time/This month. Current-month chart sums **your allocations**, not full bill totals, for one selected currency. Five buckets are days 1–7, 8–14, 15–21, 22–28, 29–31; future dates are excluded from the month view/chart. |
| Group Activity | Server audit events with occurrence timestamp and resource revision. Revisions and event dates come from the server. |
| Notifications | Other actors' activity with a valid timestamp, newest first; unread means timestamp exceeds this account's local watermark. Mark all read advances it without moving backward. Open an existing record, otherwise its group. |
| Search | Search loaded accessible group names/currencies/types and transaction title, group, currency, date, category, note, or localized labels. Scope All/Groups/Expenses/Payments. Expose partial loading/errors; this is not a separate global search endpoint. |
| Reminders | Debts owed to the current linked participant, from active groups with fresh, consistent data. Review/edit the localized message, then open a share sheet. Disable obsolete/offline/cached actions; opening a chooser does not prove delivery. |
| Friends | Active other participants grouped by linked UID; unlinked people keyed by group ID plus participant ID. Show name, shared-group count, participant-only state, and group links. |
| Help | Expandable product answers, local-versus-shared behavior explanations, and support browser link with failure handling. Current support target is the repository's GitHub issue creation page. |

### Export

Export the selected group's active records through a native document destination/share flow.
Use UTF-8, CRLF rows, quote every cell, double embedded quotes, stable decimal-point money
and ISO dates. Neutralize spreadsheet formulas for cells whose trimmed first character is
`=`, `+`, `-`, or `@`, or which begin with tab/carriage return, by prefixing an apostrophe.

The exact header is:

```csv
record_type,id,group,date,title,currency,amount,paid_by,shares_or_payee,category,note
```

Expense rows use `expense`; repayment rows use `repayment`. Payers/shares use semicolon-
separated `Name: amount` text. Sort expenses by ascending date/ID, followed by repayments
by ascending date/ID. Current CSV exports the actual group-currency charge and allocations;
it has no additional columns for original receipt metadata. Distinguish cancel, save failure,
and successful save. [GroupTools.kt](app/src/main/java/com/dts/splitthebill/ui/GroupTools.kt)
is the byte-format reference.

### Settings, locking, and deletion

| Setting | Default and persistence |
| --- | --- |
| Appearance | `SYSTEM`; alternatives `LIGHT`, `DARK`; device-local. |
| Language | System; alternatives `en`, `fr`, `es`; device-local, across accounts. |
| Default currency | `EUR`; affects newly created groups only. |
| Simplify debts | `true`; device-local. |
| App lock | `false`; device-local; system authentication required to enable or disable. |
| Notification watermark | Zero/unread initially; stored per UID on this device. |

For iOS, use LocalAuthentication with device-owner authentication where supported. Relock
after leaving the foreground, hide sensitive app-switcher content, and keep content gated
until lock preferences are known. A preference-read error must not silently disable lock.
Android screenshot protection has no exact universal iOS equivalent; use native privacy
overlays and test scene transitions instead of claiming complete screenshot prevention.

Account deletion must follow this order:

1. Read fresh owned groups, their revisions, members, and eligible replacement owners.
2. Require a different existing member for **every** owned group, including archived groups.
   A sole-owner group with no replacement blocks deletion until membership is resolved.
3. Require typed `DELETE` and explain the effect. Submit `v1DeleteAccount` with all transfers.
4. The backend transfers ownership, revokes memberships, removes user-group projections,
   anonymizes linked participants, removes profile fields and the Firebase Auth user.
   Shared expenses, settlements, IDs, and historical obligations remain.
5. Only after success, detach listeners, remove this account's drafts, sign out, clear visible
   state and persistent Firestore data using the SDK lifecycle, and remove relevant local
   auth/Keychain/app data. Preserve a recoverable state if the server request fails.

iOS cannot perform Android's application-data wipe/process-close operation. Implement the
equivalent explicit cleanup of app-owned storage and authentication state; do not let a
device backup restore deleted account data. Document any provider-token cleanup required by
the iOS authentication providers you add.

### Required UI states

| State | User-visible behavior |
| --- | --- |
| Loading | Progress/placeholder until data resolves. Do not imply a zero balance from missing data. |
| Empty | Explain the state and provide a relevant Create/Join/View groups action. |
| Partial load failure | Retain successfully loaded groups, identify missing data, and allow retry. |
| Offline / cached | Clearly label cached views; allow local expense drafts; gate shared writes. |
| Saving | Prevent duplicate submits and show progress. |
| Confirmed | Show “Saved” only after the callable confirms, then show authoritative record data. |
| Validation failure | Localized actionable message; keep form contents. |
| Network failure | Keep contents and submitted operation identity for an unchanged retry. |
| Stale revision | Keep local work; offer Keep draft and explicit Reload server version. Never silently overwrite. |
| Restored draft | Explain that the draft is local; compare its starting revision to the server. |
| Forbidden / removed | Explain lost access or missing record and provide a safe return route. |
| Destructive action | Explicit confirmation for expense/repayment removal, archive, account deletion. |

## Design system and color palettes

### Visual identity

Use warm off-white canvases, white cards, deep ink balance heroes, emerald actions, muted
teal accents, and terracotta debt/destructive accents. Prefer generous spacing, rounded
rectangles, pill filters, strong amounts, outline icons, and initials avatars. Default to
the product palette; Android dynamic system colors are off by default.

The authoritative colors are in [Color.kt](app/src/main/java/com/dts/splitthebill/ui/theme/Color.kt)
and [Theme.kt](app/src/main/java/com/dts/splitthebill/ui/theme/Theme.kt). Hex values below are
opaque **sRGB `#RRGGBB`**, except explicitly stated opacity. Create matching named iOS Color
Assets with light/dark variants. Use semantic roles, rather than one green for every purpose.

### Complete semantic palette

These are all 32 explicitly configured color roles. Other Material library defaults are not
additional product palette tokens; use native iOS behavior for unlisted platform overlays.

| Role | Light | Dark | Use |
| --- | --- | --- | --- |
| `primary` | `#1A8A5C` | `#78DDAF` | Main action, credit, active accent. |
| `onPrimary` | `#FFFFFF` | `#1B1E1D` | Content on primary fills. |
| `primaryContainer` | `#E4F7ED` | `#173632` | Soft green cards, avatars, selected accents. |
| `onPrimaryContainer` | `#1A8A5C` | `#78DDAF` | Content on primary containers. |
| `secondary` | `#D9634A` | `#F0A18F` | Debt and secondary warm accent. |
| `onSecondary` | `#FFFFFF` | `#1B1E1D` | Content on secondary fills. |
| `secondaryContainer` | `#FBE9E5` | `#402B26` | Warm tinted containers. |
| `onSecondaryContainer` | `#D9634A` | `#F0A18F` | Content on warm containers. |
| `tertiary` | `#27636A` | `#91D3DC` | Teal comparison/trip accents. |
| `onTertiary` | `#FFFFFF` | `#00363D` | Content on tertiary fills. |
| `tertiaryContainer` | `#D4F5F5` | `#163A40` | Trip tiles and teal containers. |
| `onTertiaryContainer` | `#16474D` | `#BCEBF0` | Content on teal containers. |
| `background` | `#F5F4F0` | `#141716` | Page canvas. |
| `onBackground` | `#1B1E1D` | `#E2F1ED` | Primary page text. |
| `surface` | `#FFFFFF` | `#202422` | Cards, fields, navigation surfaces. |
| `onSurface` | `#1B1E1D` | `#E2F1ED` | Primary surface text. |
| `surfaceVariant` | `#EDECE7` | `#173632` | Alternate containers. |
| `onSurfaceVariant` | `#5C6260` | `#B5CBC5` | Supporting text and neutral icons. |
| `surfaceContainerLowest` | `#FFFFFF` | `#061816` | Lowest tonal surface. |
| `surfaceContainerLow` | `#FFFFFF` | `#0C2522` | Low tonal surface. |
| `surfaceContainer` | `#EDECE7` | `#202422` | Neutral chips and container fills. |
| `surfaceContainerHigh` | `#EDECE7` | `#173632` | Elevated containers. |
| `surfaceContainerHighest` | `#EDECE7` | `#1B1E1D` | Highest tonal surface. |
| `outline` | `#8E9491` | `#66827C` | Input/border outlines. |
| `outlineVariant` | `#D9D8D2` | `#173632` | Subtle dividers and outlines. |
| `inverseSurface` | `#1B1E1D` | `#E2F1ED` | Selected chip / inverse surface. |
| `inverseOnSurface` | `#FFFFFF` | `#141716` | Content on inverse surfaces. |
| `inversePrimary` | `#78DDAF` | `#1A8A5C` | Accent on inverse surfaces. |
| `error` | `#D9634A` | `#FFB4AB` | Errors and destructive state. |
| `onError` | `#FFFFFF` | `#1B1E1D` | Content on error fills. |
| `errorContainer` | `#FBE9E5` | `#5C1A1A` | Error notice fill. |
| `onErrorContainer` | `#6D2317` | `#E2F1ED` | Content on error notices. |

### Named color aliases and balance hero

Existing aliases are useful when comparing screenshots to the code:

| Named token(s) | Hex |
| --- | --- |
| `Ink` | `#1B1E1D` |
| `SeaGlass`, `Tide`, `Positive` | `#1A8A5C` |
| `Apricot`, `Negative` | `#D9634A` |
| `Mist`, `Canvas` | `#F5F4F0` |
| `Paper` | `#FFFFFF` |
| `MintWash` | `#E1F5EA` |
| `MintLine` | `#D9D8D2` |
| `SurfaceMuted` | `#EDECE7` |
| `SupportText` | `#5C6260` |
| `MutedText` | `#8E9491` |
| `PositiveSoft` | `#E4F7ED` |
| `NegativeSoft` | `#FBE9E5` |
| `Night` | `#141716` |
| `NightSurface` | `#202422` |
| `PaleSeaGlass` | `#78DDAF` |
| `PaleApricot` | `#F0A18F` |
| `NightDeep` | `#061816` |
| `NightSoft` | `#0C2522` |
| `NightElevated` | `#173632` |
| `NightOutline` | `#66827C` |
| `NightText` | `#E2F1ED` |
| `NightMuted` | `#B5CBC5` |
| `NightError` | `#FFB4AB` |
| `NightErrorContainer` | `#5C1A1A` |

Use the semantic table for actual components: for example `MintWash` is not the current
`primaryContainer` value. The balance hero deliberately stays dark in both appearances:

| Hero property | Light appearance | Dark appearance |
| --- | --- | --- |
| Container | `#1B1E1D` | `#173632` |
| Main content | `#FFFFFF` | `#E2F1ED` |
| Supporting text | White at 75% opacity | `#B5CBC5` |
| Credit accent | `#78DDAF` | `#78DDAF` |
| Debt accent | `#F0A18F` | `#F0A18F` |

Never put the light theme's dark supporting text on the dark hero. Pair foregrounds with
their container roles. Use labels/signs for debt and credit so color is not the only cue.

### Typography

Android uses the system sans-serif family, without a bundled custom font. Use the iOS system
family as the native counterpart, with Dynamic Type and semantic text styles. Baseline
numbers below describe Android's configured styles, not fixed sizes that should defeat
accessibility scaling on iOS. See [Type.kt](app/src/main/java/com/dts/splitthebill/ui/theme/Type.kt).

| Style | Size | Line height | Weight | Tracking |
| --- | --- | --- | --- | --- |
| Headline large | 32 | 38 | Extra bold / 800 | −0.8 |
| Headline medium | 26 | 32 | Extra bold / 800 | −0.6 |
| Title large | 22 | 27 | Extra bold / 800 | −0.4 |
| Title medium | 17 | 23 | Bold / 700 | Default |
| Body large | 16 | 24 | Regular / 400 | 0 |
| Label large | 14 | 20 | Bold / 700 | 0 |

Other Material typography roles use library defaults; inspect screen overrides rather than
assuming this table defines every label. Common overrides: main balance 40, expense amount
entry 48, saved expense total 36, group title 24, row text 13–15, supporting text 11–13.
Keep amounts prominent and format them without binary floating-point conversion.

### Spacing, shape, components, and icons

Android dp/sp values are reference dimensions; use points and native font scaling on iOS.

| Element | Reference specification |
| --- | --- |
| Spacing vocabulary | 4, 6, 8, 10, 12, 14, 16, 18, 20, 22, 24. |
| Page margins | Usually 16–20; auth centered at a maximum width of 420; generic pages up to 900; expense detail/action area up to 680. |
| Shape scale | Extra small 8, small 12, medium 18, large 24, extra large 30. |
| Standard card | Surface fill, radius 24, default padding 16, subtle 0.5 dp Android elevation. Reproduce the light visual separation with native shadow/tonal surfaces. |
| Hero / notices | Hero radius 28 and padding 22; notice radius 20 and padding 16. |
| Primary/secondary action | Radius 18; feature buttons at least 52 high; expense submit/FAB at least 56. |
| Currency/date selector | Full-width outlined field, at least 64 high; searchable currency sheet/dialog; native calendar confirmation. |
| Filter chips | Pill shape, minimum visual height 36; selected inverse fill; add a sufficiently large accessible hit area. |
| Split selector | Pill/segmented group, 4 choices normally; wraps into 2 columns above Android fontScale 1.3. Provide equivalent Dynamic Type adaptation. |
| Avatar | Circular primaryContainer/onPrimaryContainer, up to two initials, `?` fallback; common sizes 34/48, profile 88. |
| Group tile | Rounded square, radius one-third of its size; outline icon at half its size. |
| Footer | Sticky primary action above the safe area/keyboard; measure its height so scroll content remains reachable. |
| Charts | Green bar chart and proportion bars with spoken amounts; small rounded bar ends. |

Group icons: Trip → airplane with tertiary container, Home → house with primary container,
Friends → restaurant with secondary container, Couple/Other → heart with secondary container.
Category icons: Food → restaurant, Groceries → shopping cart, Transport → taxi, other tokens
→ receipt. iOS may use equivalent SF Symbols; this is an icon mapping, not a requirement to
embed Android Material assets. Use user-facing accessibility names on actionable icons.

Visual references are in [app/design](app/design), including
[Design Board](<app/design/Split the Bills - Design Board.html>),
[Prototype](<app/design/Split the Bills - Prototype.html>), and
[reference screenshots](app/design/screenshots). These are historical references; current
Compose screens and the palette above take priority when a prototype differs.

## Money, splits, and balances

The normative algorithm is [calculations-v1.md](docs/calculations-v1.md), with executable
fixtures in [splits-v1.json](shared/fixtures/splits-v1.json). Port all fixtures to Swift.

### Representation and input

- Store/transmit money in integer **minor units**, with currency code and exponent. MAD 780
  is `78000` with exponent 2; JPY 780 is `780` with exponent 0; KWD 1.001 is `1001` with exponent 3.
- JSON integers, individual balances and checked results must fit ±`9,007,199,254,740,991`.
  Use checked `Int64` for storage; API precision is narrower than the full Int64 range.
- Multiplication of two otherwise safe values can exceed Int64. Use full-width integer
  arithmetic or a verified arbitrary-precision helper for products/division/remainders.
  `Double`/`Float` are unsuitable for money, conversions, percentages, or intermediate rates.
- Currency metadata for new records comes from the committed v1 catalog, including the
  deployment-packaged `functions/currencies.json` copy. Node/ICU defaults must not change
  that precision. Existing groups continue to use their stored exponent.
- Package [currencies.json](shared/contracts/v1/currencies.json), including `codes` and
  `exponents`, in the iOS app. Search by code and localized name. Use the group-stored
  exponent for its ledger, and the catalog/stored original exponent for foreign receipts.
- UI accepts an unsigned decimal point or comma, normalizing comma to point. Reject grouping
  separators, mixed decimal conventions, signs, scientific notation, overprecision, and overflow.
  Parse the normalized decimal string directly to minor units; never parse through Double.
- The API has integers, not localized money strings. Dates are strict valid `YYYY-MM-DD`
  calendar days, independent of timezone. Audit timestamps are Firestore timestamps or UTC
  RFC 3339 strings at callable boundaries.

### Allocation

All modes require 1–100 unique participant IDs, valid ASCII `[A-Za-z0-9_-]{1,128}` IDs, and
a positive total. Relevant input amounts/weights and sums are checked.

| Mode | Validation and calculation |
| --- | --- |
| `EQUAL` | Weight 1 for every selected participant. |
| `EXACT` | Nonnegative minor amounts whose checked sum equals the relevant total. |
| `PERCENTAGE` | Positive integer `basisPoints` totaling 10,000. `33.33%` → 3333. |
| `WEIGHTED` | Positive integer `shares`; checked sum within the safe range. |

For proportional modes, compute each floor and remainder with exact integer arithmetic:

```text
product       = totalMinor × participantWeight
baseShare     = product / totalWeight       (integer division)
remainder     = product % totalWeight
leftoverUnits = totalMinor − sum(baseShare)
```

Distribute leftover units by **descending remainder**, breaking exact ties by ascending
ASCII participant ID. Return allocations in ascending participant-ID order. Input ordering
must not affect the result. For 100 minor units shared equally by `a`, `b`, `c`, the result
is 34, 33, 33. The allocation sum must equal the exact total.

### Balance semantics and suggested repayments

```text
sum(contributions) = sum(allocations) = expense.amountMinor
expense delta(person) = contribution(person) − allocation(person)
settlement from A to B: delta(A) += amount; delta(B) -= amount
sum(group balances) = 0
```

A positive balance means the person receives money; a negative balance means they owe it.
An edit reverses the complete old record before applying the complete replacement. Soft
deletion only reverses the active record. Never mutate balances independently from the expense
or repayment, and never recalculate historical records using a current market exchange rate.

For simplified suggestions, repeatedly pair the largest debt with the largest credit, with
participant-ID tie-breaking, transferring the smaller remaining amount. The algorithm is
deterministic; it does not guarantee the globally smallest transfer count. With simplification
off, reconstruct counterparties from expenses and offset repayments per pair; the resulting
plan must reconcile to all authoritative balances. Both behaviors are in
[GroupTools.kt](app/src/main/java/com/dts/splitthebill/ui/GroupTools.kt).

## Foreign receipts and actual bank charges

This optional feature accounts for the **actual** exchange cost and fees already included
in a payment. It appears when receipt currency differs from group currency; normal group-
currency expenses do not require a second amount.

Example: a MAD group pays a Swiss restaurant bill. The original bill is 63 CHF; the bank
actually deducts 780 MAD. Each person's obligation is their original price divided by 63,
multiplied by 780, with only the final minor-unit allocation rounded deterministically.

| Receipt price | Displayed percentage | Final group-currency share |
| --- | --- | --- |
| 20.00 CHF | 31.75% | 247.62 MAD |
| 18.00 CHF | 28.57% | 222.86 MAD |
| 25.00 CHF | 39.68% | 309.52 MAD |
| **63.00 CHF** | **100%** | **780.00 MAD** |

The payer is credited for all 780 MAD but also owes their own allocated meal share. If they
ordered the 20 CHF meal, their resulting credit is 532.38 MAD.

### Required entry and explanation

1. Select **Receipt currency → CHF**.
2. Enter **Receipt total → 63.00 CHF**.
3. Enter **Actual amount charged → 780.00 MAD**, including any conversion/bank fees being shared.
4. Select **Original prices** and enter 20, 18, 25 CHF for the three people.
5. Show each original price, explanatory percentage, converted MAD share, and exact MAD total.
6. Save both totals/currencies and exact original entries; show them again on detail and edit.

Explain that no exchange-rate lookup is needed. A separately charged fee is included only
if the user includes it in the actual-charge total. Do not invent an extra fee or treat the
difference between currencies as a fee amount.

### Calculation and editing rules

- Main `expense.currency`, `amountMinor`, contributions, allocations, and balances remain
  in the **group currency**. `originalAmount` describes the **receipt**, not the bank charge.
- For `EXACT`, split entry amounts are **original-currency minor units** and must sum exactly
  to `originalAmount.amountMinor`. Use their full ratios to split the group-currency charge.
  Preserve zero-price participants with zero converted shares.
- Equal/percentage/weighted modes remain available. Apply their dimensionless weights
  directly to the bank charge; do not first round an original-currency allocation and then
  convert it. A one-minor-unit receipt can still split a much larger charge correctly.
- Validate positive receipt/charge totals, supported different currency, correct original
  exponent, active participants, original-price sum, and target-currency precision.
- Displayed percentages are rounded labels only. Never calculate money from those labels
  or from a rounded exchange rate.
- Changing to a different receipt currency clears exact entry values. Reselecting the same
  currency keeps them. Returning to group currency uses an entered bank charge as the main
  amount when available and clears original-currency exact values for re-entry.
- Switching to an ordinary expense clears `originalAmount` in the replacement request.
- Restore receipt total/exponent and bank charge separately in drafts and saved edits.

The shared `convertedCases` fixtures cover this example, stable ties, zero original shares,
JPY/KWD precision differences, safe integer boundaries, and avoidance of intermediate rounding.

## Architecture and local persistence

### Trust boundary

```mermaid
flowchart LR
    UI[SwiftUI screens] --> VM[Presentation state and actions]
    VM --> DOMAIN[Pure Swift money and split rules]
    VM --> REPO[Repositories]
    REPO --> AUTH[Firebase Auth]
    REPO --> READ[Authorized Firestore listeners]
    REPO --> CALL[Versioned callable Functions]
    REPO --> LOCAL[Account-scoped drafts and local preferences]
    CALL --> TX[Admin SDK transaction]
    TX --> RECORDS[Records, balances, activity, operation receipt]
```

Clients may read authorized Firestore data. **All shared writes go through callable Functions**,
including owner actions. The server authorizes the actor, validates inputs/revisions, calculates
allocations, checks zero-sum invariants, and commits records, balances, activity, and the
idempotency receipt atomically. Firebase Auth profile updates use Auth's own API.

Suggested native organization:

```text
App/                 app lifecycle, dependency assembly, environments, navigation
DesignSystem/        semantic colors, typography, cards, chips, avatars, action footers
Features/            Auth, Home, Groups, Expenses, Settlements, Activity, Profile, Help
Domain/              checked money, allocations, balances, repayment plans, pure models
Data/Auth/           Firebase Auth adapter
Data/Firestore/      authorized listeners and wire-to-domain decoding
Data/Functions/      request/response DTOs, errors, operation identity
Data/Local/          drafts, preferences, migration and cleanup
Tests/               shared fixtures, presentation tests, integration/UI scenarios
```

Use observable presentation state on the main actor and repository abstractions for platform
services. `TabView`/navigation stacks, sheets, native calendar selection, document export,
share sheets, and LocalAuthentication are suitable mappings. SwiftData/Core Data/SQLite
can store drafts; select based on the agreed deployment target. UserDefaults is appropriate
for non-sensitive device preferences; Firebase manages auth credentials. Never store account
passwords in draft/preferences data.

### Draft contract

Scope each draft by `(ownerUid, groupId, expenseId-or-new)`. Persist:

```text
ownerUid, groupId, expenseId?, operationId, expectedRevision?, title, amount text,
payerParticipantId, selectedParticipantIds, splitMode, entryValues (text by person),
date, category, note, updatedAt, receiptCurrency, receiptCurrencyExponent,
chargedAmount text
```

Keep user input as text so incomplete forms can be restored. Android debounces expense saves
by 350 ms and also persists on navigation; implement comparable durability. Older drafts
without conversion fields default to ordinary group-currency entry. Do not share drafts
across accounts or discard them on a failed save. Remove them after confirmed success or
explicit discard. Settlement editing currently has presentation state, not the same Room
expense-draft persistence guarantee.

Freeze the complete submitted payload and its UUID operation ID for retries. An unchanged
retry must reuse that identity. A new submission intent/payload after an attempted submission
must use a new operation ID, or the backend rejects `OPERATION_ID_REUSED`. Retain starting
resource revision and expose conflicts rather than silently adopting a newer revision.

### Cache and offline behavior

Use Firestore cache for offline viewing, with cache metadata visible. Saving a local draft
does not mean the group has been updated. Do not queue direct Firestore writes as an offline
mutation system; the app gates shared changes on connectivity and awaits callable confirmation.

Group root, members, records, and balances arrive through separate listeners and can briefly
disagree while updating. Keep a plan non-actionable until records and balances reconcile.
Detach listeners on sign-out/account changes; clear stale screen state before another account
can see it. The current Android client listens to full group collections and filters/sorts
locally; it does not have a backend pagination/search API.

## Firebase setup for iOS

### Dependencies and environments

Use the same Firebase project as Android **within each environment**, so both platforms see
the same Auth identities and ledger. Staging and production should be separate projects.
Local development uses `demo-split-the-bills`, the default Firestore database, and Functions
in **`europe-west1`**. There is no independent custom REST application server.

Current server implementation is TypeScript on Node 22, with Admin SDK transactions. Global
Functions options set `memory: "256MiB"` and `maxInstances: 10` in functions/src/index.ts.
Dependency versions are pinned by functions/package.json and functions/package-lock.json.

Add the Apple Firebase SDK through Swift Package Manager using
`https://github.com/firebase/firebase-ios-sdk`. Select `FirebaseAuth`, `FirebaseFirestore`,
`FirebaseFunctions`, `FirebaseAppCheck`, and their core dependency. Pin the resolved SDK
release in the iOS project and choose a compatible Xcode/deployment target; this Android
repository does not prescribe them. See [official Apple setup](https://firebase.google.com/docs/ios/setup).

| Environment | Backend | App Check | Configuration |
| --- | --- | --- | --- |
| Local | Auth/Firestore/Functions emulators | No production attestation; local Functions disable enforcement | Explicit demo project and emulator hosts before any requests. |
| Staging | Real staging project | Registered debug provider/token for simulator/development when needed | Staging Apple app registration and `GoogleService-Info.plist`. |
| Production | Real production project | Configured Apple attestation | Production Apple registration, entitlements, signing, and project file. |

For real projects, register an **Apple app with its own chosen bundle ID**, download its
`GoogleService-Info.plist`, and include the correct environment's configuration. Android's
package registration is not an Apple registration. Enable Email/Password and, if used,
Google in Firebase Authentication. There are no custom backend `.env` secrets required by
current Functions. Do not bundle service-account/Admin SDK credentials.

Firebase Storage, Messaging, analytics, purchases, camera, contacts, and bank SDKs are not
needed for the current feature set.

### Authentication and attestation

Use Firebase Auth account creation/sign-in/password reset/sign-out and profile update
operations. Observe auth changes. For Google, configure the Apple Google Sign-In integration
and URL callback, then exchange the Google credential with Firebase Auth. Android's Web
client-ID Gradle property is not an iOS configuration instruction. Follow
[Apple Google sign-in setup](https://firebase.google.com/docs/auth/ios/google-signin).

Outside emulators, deployed mutation Functions **already enforce App Check**, as does the
invitation-list handler. Firestore console enforcement is separate. Set the provider factory
before Firebase initialization; register and test the Apple provider. Use App Attest with
an appropriate DeviceCheck fallback strategy for supported devices. Use a registered debug
token for staging simulator testing and keep the debug provider out of production. See
[App Attest](https://firebase.google.com/docs/app-check/ios/app-attest-provider) and
[Apple debug-provider setup](https://firebase.google.com/docs/app-check/ios/debug-provider).

### Illustrative Swift emulator bootstrap

This is a starting point for the new iOS client, not an existing or compiled project file.
Run once at startup in an emulator-only build, before Auth, listeners, or callable requests.
The following configuration values are placeholders for the local demo project.

```swift
import Foundation
import FirebaseCore
import FirebaseAuth
import FirebaseFirestore
import FirebaseFunctions

struct LocalBackend {
    let auth: Auth
    let database: Firestore
    let functions: Functions

    static func configure(host: String = "127.0.0.1") -> LocalBackend {
        precondition(FirebaseApp.app() == nil, "Configure the backend once")
        let demo = FirebaseOptions(
            googleAppID: "1:1234567890:ios:0123456789abcdef",
            gcmSenderID: "1234567890"
        )
        demo.projectID = "demo-split-the-bills"
        demo.apiKey = "AIzaSy000000000000000000000000000000000"
        FirebaseApp.configure(options: demo)

        let authClient = Auth.auth()
        authClient.useEmulator(withHost: host, port: 9099)
        let store = Firestore.firestore()
        let localSettings = store.settings
        localSettings.host = "\(host):8080"
        localSettings.isSSLEnabled = false
        localSettings.cacheSettings = MemoryCacheSettings()
        store.settings = localSettings
        let callableClient = Functions.functions(region: "europe-west1")
        callableClient.useEmulator(withHost: host, port: 5001)
        return LocalBackend(auth: authClient, database: store, functions: callableClient)
    }
}
```

Memory-only cache here avoids stale data after resetting the in-memory server. Also test
persistent cache for offline parity. An iOS simulator on the same Mac as the backend uses
`127.0.0.1`. For a physical iPhone or server on another computer, use a reachable development
host, and intentionally adjust the server's loopback-only bindings. Changing only the
client host does not expose a server listening on loopback.

Configure debug-only HTTP/local-network permissions for the chosen host and device;
production remains HTTPS. See Apple's [App Transport Security](https://developer.apple.com/documentation/bundleresources/information-property-list/nsapptransportsecurity)
and [local-network purpose string](https://developer.apple.com/documentation/bundleresources/information-property-list/nslocalnetworkusagedescription).
Firebase documents the SDK routing APIs in its
[Auth](https://firebase.google.com/docs/emulator-suite/connect_auth),
[Firestore](https://firebase.google.com/docs/emulator-suite/connect_firestore), and
[Functions](https://firebase.google.com/docs/emulator-suite/connect_functions) emulator guides.

Android debug uses an emulator-only HTTP callable adapter to avoid a production Installations
dependency with placeholder credentials. Prefer the official Apple Functions emulator SDK
and verify it with the chosen release. If the same demo-credential issue occurs, an explicit
emulator-only HTTP adapter may use the raw protocol below. Use the official callable SDK
with Auth and App Check for production.

## Callable API reference

Read [api-v1.md](docs/api-v1.md) and the [contract manifest](shared/contracts/v1/callables.json).
The manifest is not a complete JSON Schema for every handler. The exports in
[index.ts](functions/src/index.ts) and backend parsers define actual accepted fields.
Unknown fields are rejected: request DTOs must not serialize entire UI/domain objects.

### Envelope, idempotency, and responses

Select `Functions.functions(region: "europe-west1")`. Except public `v1ApiInfo`, handlers
require Firebase Auth; deployed protected handlers also require App Check. The SDK supplies
the callable transport and credentials.

Every mutation has `apiVersion: "v1"` and UUID `operationId`, plus its operation fields.
Creates omit `expectedRevision`. Resource revisions start at 1. Updates/deletes use the
revision of the resource they modify, unless the catalog explicitly specifies group revision.

Typical successful mutation response:

```json
{
  "apiVersion": "v1",
  "operationId": "e7b5f664-76c8-4de5-9db9-ae284d516438",
  "resourceId": "expense_123",
  "revision": 3,
  "groupRevision": 8,
  "committedAt": "2026-12-03T12:00:00.000Z",
  "replayed": false
}
```

`groupRevision` and other extras depend on the handler. Expense create/update return
`allocations`; group creation returns the owner's `participantId`. The response `revision`
belongs to `resourceId`. Server assigns create IDs. Callable timestamps are RFC 3339 strings;
Firestore timestamps are native timestamp values.

The same UID/UUID/callable/canonical request replays the receipt with `replayed: true`.
Changed content or another callable reusing the UUID fails with `OPERATION_ID_REUSED`.
Receipts contain a 30-day expiry field; TTL cleanup is deployment configuration, not a
promise of unlimited replay protection.

`v1ApiInfo` accepts an empty SDK payload and returns API version, minimum client API version,
and environment. Read-only `v1ListInvitations` still requires API version, UUID operation ID,
and group ID in its parser. It returns `{apiVersion, invitations}` without the mutation receipt
envelope. This call does not create a mutation receipt.

### Complete callable catalog

Operation fields below are in addition to the API/operation envelope, except `v1ApiInfo`.
Owner and creator/owner actions also require group membership.

| Callable | Access | Required operation fields | Optional fields / response details |
| --- | --- | --- | --- |
| `v1ApiInfo` | Public | None | API compatibility/environment metadata. |
| `v1CreateGroup` | Signed in | `name`, `currency`, `participantName` | `groupType` defaults to `OTHER`; returns group ID, owner participantId, revision. |
| `v1RenameGroup` | Owner | `groupId`, `expectedRevision`, `name` | Optional `groupType`; omission preserves type. Uses group revision. |
| `v1ArchiveGroup` | Owner | `groupId`, `expectedRevision`, `archived: true` | Uses group revision; unarchive unsupported. |
| `v1CreateParticipant` | Owner | `groupId`, `name` | Returns participant ID/revision and groupRevision; creates zero balance. |
| `v1CreateInvitation` | Owner | `groupId`, `expiresInSeconds`, `maxUses` | Initial result: token, code, expiresAt, invitation revision, groupRevision. |
| `v1ListInvitations` | Owner | `groupId`, API/operation envelope | Up to 100 safe metadata objects; never secrets/hashes. |
| `v1RevokeInvitation` | Owner | `groupId`, `invitationId`, `expectedRevision` | Uses invitation revision. |
| `v1RedeemInvitation` | Signed in | Exactly one `token` or `code` | No groupId needed; returns joined group ID and participantId, initially null for a new member. |
| `v1ApproveParticipantLink` | Owner | `groupId`, `participantId`, `memberUid`, `expectedRevision` | Uses group revision; returns participant revision and groupRevision. |
| `v1CreateExpense` | Member | `groupId`, `expense` | Returns calculated group-currency allocations. |
| `v1UpdateExpense` | Creator/owner | `groupId`, `expenseId`, `expectedRevision`, complete `expense` | Uses expense revision. |
| `v1DeleteExpense` | Creator/owner | `groupId`, `expenseId`, `expectedRevision` | Soft deletion and reversal. |
| `v1CreateSettlement` | Member | `groupId`, `settlement` | Returns settlement ID/revision/groupRevision. |
| `v1UpdateSettlement` | Creator/owner | `groupId`, `settlementId`, `expectedRevision`, complete `settlement` | Uses settlement revision. |
| `v1DeleteSettlement` | Creator/owner | `groupId`, `settlementId`, `expectedRevision` | Soft deletion and reversal. |
| `v1DeleteAccount` | Signed in | `confirmation: "DELETE"` | ownershipTransfers defaults to []; must exactly cover owned groups; returns transferredGroupIds. |

Archive blocks all six expense/settlement mutations. It does not imply a blanket ban on
group metadata/member management. There is no manual balance/activity mutation API.

### Example: group creation

Call `v1CreateGroup` with:

```json
{
  "apiVersion": "v1",
  "operationId": "66d91a6b-e707-43c2-b3b5-afbc0f616fea",
  "name": "Switzerland trip",
  "currency": "MAD",
  "participantName": "Alex",
  "groupType": "TRIP"
}
```

Backend freezes the currency exponent from its catalog and links the caller's owner
participant. Add other participants before inviting members when no available places exist.

### Example: complete foreign expense request

Call `v1CreateExpense` with:

```json
{
  "apiVersion": "v1",
  "operationId": "b922c53f-a294-48fb-9bba-bccf358ef03b",
  "groupId": "group_123",
  "expense": {
    "title": "Restaurant in Switzerland",
    "amountMinor": 78000,
    "currency": "MAD",
    "contributions": [{ "participantId": "p_alex", "amountMinor": 78000 }],
    "originalAmount": { "amountMinor": 6300, "currency": "CHF", "currencyExponent": 2 },
    "split": {
      "mode": "EXACT",
      "entries": [
        { "participantId": "p_alex", "amountMinor": 2000 },
        { "participantId": "p_blair", "amountMinor": 1800 },
        { "participantId": "p_cara", "amountMinor": 2500 }
      ]
    },
    "date": "2026-12-03",
    "category": "FOOD",
    "note": "Actual card charge includes conversion fees."
  }
}
```

IDs are illustrative; use real server IDs. Expected allocations are `p_alex: 24762`,
`p_blair: 22286`, `p_cara: 30952` MAD minor units. For an ordinary expense, omit/null
`originalAmount`; exact amounts then sum to main amountMinor. Note is optional/null.
Other split shapes:

```json
{"mode":"EQUAL","entries":[{"participantId":"p_alex"},{"participantId":"p_blair"}]}
```

```json
{"mode":"PERCENTAGE","entries":[{"participantId":"p_alex","basisPoints":3333},{"participantId":"p_blair","basisPoints":6667}]}
```

```json
{"mode":"WEIGHTED","entries":[{"participantId":"p_alex","shares":1},{"participantId":"p_blair","shares":3}]}
```

An update adds `expenseId` and `expectedRevision` to the outer request and sends a complete
replacement expense. Omitted/null originalAmount clears old receipt metadata. Never send
calculated allocations, author UID, server timestamps, or balance deltas as expense input.

### Example: external repayment

Call `v1CreateSettlement` with:

```json
{
  "apiVersion": "v1",
  "operationId": "9cacb77e-8968-4ba8-b2c5-0d55bf038173",
  "groupId": "group_123",
  "settlement": {
    "fromParticipantId": "p_blair",
    "toParticipantId": "p_alex",
    "amountMinor": 22286,
    "currency": "MAD",
    "date": "2026-12-03",
    "note": "Paid outside the app"
  }
}
```

Settlements have no foreign-receipt metadata. Record the group-currency amount; from/to
must differ. Update adds settlementId/expectedRevision and a complete replacement settlement.

### Example: account deletion with transfer

Call `v1DeleteAccount` with:

```json
{
  "apiVersion": "v1",
  "operationId": "a15041bf-6485-40ac-a2c2-eb93c82fa271",
  "confirmation": "DELETE",
  "ownershipTransfers": [
    { "groupId": "group_123", "newOwnerUid": "other_existing_uid", "expectedRevision": 8 }
  ]
}
```

Include every owned group exactly once and no extra groups. Each target is a different
existing member. Backend handles Auth deletion; calling only the client Auth delete method
would skip the shared-record lifecycle and is not the app's deletion flow.

### Invitation secret/retry exception

Creation returns raw token/code **only on the initial successful response**. Its stored
idempotency receipt removes those secrets. Replay returns safe metadata with
`secretAlreadyIssued: true`. Show this state; do not offer a blank link for sharing or claim
the secret can be fetched again. Owner may revoke it and create a different invitation.
Keep secrets out of logs and analytics.

List objects contain `invitationId`, `revision`, `createdAt`, `expiresAt`, `revokedAt`,
`maxUses`, `useCount`. Current implementation queries at most 100 and sorts that bounded
result by creation time; it is not paginated invitation history.

### Swift callable usage and errors

The SDK payload is the request itself; do not add a `data` wrapper inside `call`:

```swift
import Foundation
import FirebaseFunctions

let backend = Functions.functions(region: "europe-west1")
backend.httpsCallable("v1CreateGroup").call([
    "apiVersion": "v1",
    "operationId": UUID().uuidString,
    "name": "Switzerland trip",
    "currency": "MAD",
    "participantName": "Alex",
    "groupType": "TRIP"
]) { reply, failure in
    if let failure = failure as NSError? {
        let details = failure.userInfo[FunctionsErrorDetailsKey] as? [String: Any]
        let stableCode = details?["errorCode"] as? String
        // Map stableCode, fields and revision details into localized presentation state.
        // Transport/Auth/App Check failures may have no app-specific details.
        _ = stableCode
        return
    }
    let response = reply?.data as? [String: Any]
    // Decode resourceId/revision, then observe authoritative group records.
    _ = response
}
```

This illustration makes one UUID per action; production repositories must persist the
UUID/request for unchanged retries. Use checked typed DTO decoding rather than unchecked
dictionary casts in screens. SDK integers may be bridged numeric objects: reject booleans,
fractional values and unsafe amounts. See [official callable usage](https://firebase.google.com/docs/functions/callable).

### Raw local diagnostic protocol

POST `{"data": REQUEST_OBJECT}` to
`http://HOST:5001/PROJECT_ID/europe-west1/CALLABLE_NAME` using `Content-Type: application/json`.
Authenticated local calls supply the Auth emulator user's ID token as `Authorization: Bearer TOKEN`.
Raw success JSON has a `result` wrapper; errors have an `error` with status/message/details.
For the public health check:

```bash
curl --fail-with-body --silent --show-error \
  -H 'Content-Type: application/json' \
  -d '{"data":{}}' \
  http://127.0.0.1:5001/demo-split-the-bills/europe-west1/v1ApiInfo
```

Expected response:

```json
{"result":{"apiVersion":"v1","minimumClientApiVersion":"v1","environment":"emulator"}}
```

## Firestore data and listeners

All IDs are opaque and immutable. Server maintains shared records and projections; the
iOS app only reads them. Financial documents keep participant IDs even after account
anonymization. Optional fields may be missing or null in historical records.

### Record shapes

| Path | Fields and meaning |
| --- | --- |
| `users/{uid}` | Server-managed lifecycle/profile mirror: optional displayName/email/photoUrl, createdAt/updatedAt, deletionState/deletedAt. Auth is the client's profile source; never write this document directly. |
| `users/{uid}/groups/{groupId}` | Membership projection: groupId, name, groupType, currency, role, participantId?, archivedAt?, groupRevision, updatedAt. May lag a canonical group revision; use the group root for owner mutations. |
| `groups/{groupId}` | name, groupType, currency, currencyExponent, ownerUid, revision, financialRecordCount, createdAt, updatedAt, archivedAt?. Count tracks financial creations, not the current visible record count after soft deletion. |
| `groups/{groupId}/members/{uid}` | uid, role (`OWNER`/`MEMBER`), participantId?, joinedAt, updatedAt, revision. Membership grants access; linking grants a personal ledger identity. |
| `groups/{groupId}/participants/{participantId}` | displayName, linkedUid?, status (`ACTIVE`/`ANONYMIZED`), createdByUid, createdAt, updatedAt, revision. |
| `groups/{groupId}/expenses/{expenseId}` | title, amountMinor, currency, contributions[], splitInput, originalAmount?, allocations[], date, category, note?, createdByUid, createdAt, updatedAt, deletedAt?, revision. |
| `groups/{groupId}/settlements/{settlementId}` | fromParticipantId, toParticipantId, amountMinor, currency, date, note?, createdByUid, createdAt, updatedAt, deletedAt?, revision. |
| `groups/{groupId}/balances/{participantId}` | participantId, signed amountMinor, currency, groupRevision, updatedAt. Positive receives, negative owes; group sum zero. |
| `groups/{groupId}/activity/{eventId}` | eventId, type, actorUid?, resourceType, resourceId, resourceRevision, **summary object**, occurredAt timestamp. |

Nested financial shapes:

```text
contributions[] = { participantId, amountMinor }      group-currency amounts
allocations[]   = { participantId, amountMinor }      server-confirmed group-currency amounts
splitInput     = { mode, entries }                   same mode-specific shape as request.split
originalAmount = { amountMinor, currency, currencyExponent } or null/absent
```

**Request field is `split`; stored field is `splitInput`.** Exact entries in a stored foreign
expense use original-currency minor units even though allocations and the main total use
the group currency. Preserve that distinction in Swift models and editing.

Activity `summary` is structured metadata, such as `{title, amountMinor, currency}` or
`{name}`; it is not the Android presentation model's `summary: String`. Decode it as an
object. Use stable event type/resource IDs to build localized labels, with title/name as
user content. Unknown types need a generic fallback.

Emitted event types include `GROUP_CREATED`, `GROUP_RENAMED`, `GROUP_ARCHIVED`,
`PARTICIPANT_CREATED`, `INVITATION_CREATED`, `INVITATION_REVOKED`, `MEMBER_JOINED`,
`PARTICIPANT_LINKED`, `EXPENSE_CREATED`, `EXPENSE_UPDATED`, `EXPENSE_DELETED`,
`SETTLEMENT_CREATED`, `SETTLEMENT_UPDATED`, `SETTLEMENT_DELETED`, `OWNERSHIP_TRANSFERRED`,
`MEMBER_REMOVED_FOR_ACCOUNT_DELETION`. The UI should tolerate unknown future event types.

### Subscriptions and decoding

Observe the current user's `users/{uid}/groups` projection. For each group needed by the
overview/detail, observe the group root, current member document, members, participants,
expenses, settlements, balances, and activity. Current Android implementation reads full
collections, includes snapshot metadata, then:

- Excludes expense/settlement documents with non-null `deletedAt`.
- Uses active participants for new input; retains historical/anonymized identities for display.
- Sorts participants by display name; owner-first members; expenses/repayments by descending
  calendar date then ID; activity by descending server occurrence time.
- Treats a group as cached if any contributing snapshot is cached.
- Reports unavailability when server-confirmed root/membership is missing; a cache miss
  alone must not be treated as proof the group was removed.

Cancel all listener registrations on account switches and replace group-specific subscriptions
when navigating. Expose per-group load failures instead of silently dropping a group from a
currency total. Handle transient partial snapshots before enabling repayment/reminder actions.

Rules are in [firestore.rules](firestore.rules): a user reads their own user document and
group projections, and members read their group and subcollections. **All client writes are
denied**, including owner writes. Private collections `invitations`, `operationReceipts`,
`invitationRateLimits`, and emulator seed metadata are not client data sources.
Use callable invitation listing, not a Firestore invitation query.

Indexes are defined in [firestore.indexes.json](firestore.indexes.json), including active
expense/settlement date ordering and activity ordering. If introducing bounded/paginated
queries, preserve authorization, soft-delete filtering, ordering, and complete-balance semantics;
do not calculate global totals from a single page of records.

## Permissions, validation, and errors

### Permission rules

| Action | Requirement |
| --- | --- |
| Read group and ledger | Current group membership. |
| Create group | Authenticated account. |
| Rename/type/archive, add named participant, invite/list/revoke, link accounts | Group owner and member. |
| Create expense/repayment | Group member; active group and referenced active participants. A participant link to the caller is not required by the backend. |
| Edit/delete expense/repayment | Record creator or group owner; member; active group. |
| Redeem invitation | Authenticated account, valid invite, capacity and rate limits. |
| Delete account | Authenticated caller, typed confirmation, complete valid owner transfers. |

Do not hide backend authorization failures behind a locally assumed role. Re-read when
membership/ownership changes; Firestore rules and Functions are authoritative.

### Validation limits

| Input | Current rule |
| --- | --- |
| Names | Group/participant 1–80 Unicode code points; no leading/trailing whitespace. |
| Expense title | 1–120 code points; no leading/trailing whitespace. |
| Note | Optional/null/empty, otherwise 1–1,000 code points with no surrounding whitespace. |
| IDs | Calculation/resource IDs use `[A-Za-z0-9_-]{1,128}`; account UID fields accept their backend-specific strings up to 128. |
| Money | Positive expense/receipt/charge/settlement totals, maximum 9,007,199,254,740,991; zero exact shares allowed. |
| Currency | Supported uppercase ISO code; ledger currency must match group; foreign receipt code differs and exponent matches catalog. |
| Split | 1–100 unique active participants; exact/percentage totals and weighted rules as above. |
| Contribution | Exactly one positive contribution equal to the main expense total. |
| Group participant cap | Current creation code rejects when the group already contains 100 participant documents, including historical documents. |
| Invitation expiry | Integer seconds from 300 to 2,592,000 (5 minutes–30 days). |
| Invitation uses | Integer 1–20; default UI intent is 1. |
| Invitation code | Generated as 10 characters with a hyphen; parser uppercases/removes hyphens and accepts 8–12 alphanumerics. Raw code input is 8–20 characters. |
| Invitation token | String 20–200 characters; provide token or code, never both. |
| Redemption rate | At most 20 attempts per UID/address key in a 10-minute window; `retryAfterSeconds` currently 600 when limited. |
| Revision | Positive safe integer for the relevant resource. |
| Dates | Strict valid `YYYY-MM-DD`, preserving the chosen day. |
| Ownership transfer list | Up to 100 entries; distinct group IDs; exact coverage of owned groups and valid different existing members. |

Swift `String.count` counts graphemes, whereas the server's string validation counts Unicode
code points; use an equivalent scalar count for accurate client limits. Validate locally for
useful feedback, but keep server validation as the authority.

### Error handling

Application errors are callable errors with a localized-on-client mapping from `details`:

```json
{
  "apiVersion": "v1",
  "errorCode": "STALE_REVISION",
  "retryable": false,
  "resourceId": "expense_123",
  "expectedRevision": 2,
  "actualRevision": 3
}
```

This is the **details object**, not an entire HTTP response. Callable message/status are
separate. The current application helper sets `retryable: false`; transport failures still
need their own retry policy. Auth/App Check rejection before the handler may have no v1 details.

| Stable code / condition | iOS behavior |
| --- | --- |
| `UNAUTHENTICATED` | Resolve Auth state and ask the user to sign in again if needed. |
| `APP_CHECK_REQUIRED` / SDK attestation failure | Report a configuration/attestation issue without losing the form; fix token/provider, then retry appropriately. |
| `INVALID_ARGUMENT` | Show localized validation guidance; inspect `fields` and optional `calculationCode`. |
| `NOT_A_MEMBER`, `OWNER_REQUIRED`, `RECORD_EDIT_FORBIDDEN` | Explain access/role change and refresh available actions. |
| `NOT_FOUND` | Explain record/group unavailability and offer return/reload. |
| `STALE_REVISION` | Keep local edits; expose expected/actual revision; explicitly reload/review before a new mutation. |
| `OPERATION_ID_REUSED` | Payload/intent changed; do not blindly retry the same ID with different data. |
| `GROUP_ARCHIVED` | Refresh archive state and disable financial changes. |
| `CURRENCY_LOCKED` | Reserved/documented contract condition; no currency-changing callable currently exists. |
| `BALANCE_INVARIANT_FAILED` | Preserve draft, stop automatic retries, show a recoverable error/support route. |
| `INVITATION_EXPIRED`, `INVITATION_REVOKED`, `INVITATION_EXHAUSTED` | Ask for a new invitation. |
| `GROUP_FULL` | Ask owner to make a participant place available; retries cannot create capacity. |
| `RATE_LIMITED` | Respect retryAfterSeconds. |
| `OWNER_TRANSFER_REQUIRED` | Use authoritative ownedGroupIds to refresh the deletion transfer choices. |
| Network/unavailable/timeout | Keep payload/operation ID; allow an unchanged retry, which may replay a prior successful commit. |
| Unknown code | Localized generic failure plus safe diagnostic logging; retain user data. |

`GROUP_FULL` is emitted by implementation and described in api-v1.md even though the manifest's
stableErrorCodes array currently omits it. Support it in iOS. Do not display raw English server
messages as the entire localization strategy.

## Localization and accessibility

Support **System default, English (`en`), French (`fr`), Spanish (`es`)** with English fallback.
Translate navigation, forms, validation, dialogs, reminders, activity labels, status, and
accessibility descriptions. Keep user-authored names/titles/notes unchanged. Keep enum tokens,
currency codes, filter identifiers, API dates, CSV headers, and wire formats stable.

Use locale-sensitive display amounts/dates and handle decimal comma/point entry without
grouping ambiguity. CSV stays decimal-point/ISO-date format. Calendar selection must round-trip
the chosen day across timezone changes. Convert server audit timestamps for local display only.

The copy reference is [English strings](app/src/main/res/values/strings.xml),
[French strings](app/src/main/res/values-fr/strings.xml), and
[Spanish strings](app/src/main/res/values-es/strings.xml). Adapt positional formatting and
plural resources into native String Catalogs rather than displaying Android placeholder syntax.
See [localization behavior](docs/localization.md).

Reproduce these accessibility behaviors with VoiceOver and Dynamic Type:

- Spoken back/action labels, semantic headings, selected/unread states, and meaningful chart
  amounts; decorative icons do not duplicate the label.
- Announce important offline/status changes without interrupting every input change.
- Show amounts and words/signs in addition to color for credit, debt, and saved/error state.
- Use native accessible control hit areas, with 48-point targets where needed to match the
  generous Android controls; small chip visuals need a larger hit area.
- Adapt at 100%, 150%, 200% text size and native accessibility sizes, in portrait/landscape,
  compact phones/iPads. Wrap action groups, long translations and split modes.
- Keep sticky actions and scrolling content reachable with the keyboard visible. Never
  clip a person's full share solely to preserve a decorative layout.

## Local development and demo accounts

Run the existing backend on the same Mac as the iOS simulator for the simplest setup.
Prerequisites are Node 22 (`.nvmrc` pins 22.13.1), npm, Java 21+ on the terminal PATH, Xcode,
and the Apple SDK dependencies selected for the new client. Android Studio's Gradle JVM does
not configure the terminal's Java used by Firebase.

### Start the backend

From the repository root:

```bash
nvm install
nvm use
java -version
npm --prefix functions ci
npm --prefix functions run check
npm --prefix functions run emulators -- --only auth,firestore,functions
```

Startup builds TypeScript, starts Auth/Firestore/Functions, and seeds demo data. Wait for
loaded `v1...` function definitions, **All emulators ready**, and **[demo] Demo data ready**.
Leave the server running. The compiled Functions entry is `functions/lib/index.js`; restart/
rebuild through this command after TypeScript changes, not merely after changing a source file.

If nvm is unavailable, a documented runtime alternative is:

```bash
npm exec --yes --package=node@22.13.1 -- \
  npm --prefix functions run emulators -- --only auth,firestore,functions
```

| Service | Default host |
| --- | --- |
| Emulator administration UI | `http://127.0.0.1:4000` |
| Authentication | `127.0.0.1:9099` |
| Firestore | `127.0.0.1:8080` |
| Callable Functions | `127.0.0.1:5001`, project demo-split-the-bills, region europe-west1 |
| Supporting hub/logging/websocket | 4400 / 4500 / 9150 |

The dashboard is a backend administration UI; the product UI is the native mobile app.
iOS does not use Android's `adb reverse` commands. All SDKs and CLI must use the same project
ID. A real project's plist paired with a demo-project server is not a consistent environment.

### Demo sign-ins

All four accounts use password **`SplitDemo123!`**, only for the local demo project:

| Email | Initial scenario |
| --- | --- |
| `alice@demo.test` | Owns Lisbon weekend and archived Mountain day trip; belongs to other populated groups. Recommended starting account. |
| `bob@demo.test` | Owns Shared apartment and Weekend plans; owes/receives across other groups. |
| `cara@demo.test` | Owns Friday movie night; exercises USD separately from EUR. |
| `dana@demo.test` | Initially no memberships; invitation and empty-state testing. Dana is an unlinked named participant in Lisbon weekend. |

Initial seed creates 5 groups, 11 expenses, 4 repayments. Weekend plans starts empty;
Mountain day trip is settled and archived. See [demo-data.md](docs/demo-data.md) for balances
and ownership scenarios. Seeding into an existing/imported database preserves completed
fixture edits instead of resetting your tests.

For the CHF/MAD feature, sign in, create a MAD Trip group, add two participants, and enter
the example foreign expense. Current demo groups are EUR/USD/GBP; the feature is not limited
to those currencies.

Fresh servers without import recreate the seed and discard prior in-memory test changes.
For persistence, use the existing import/export workflow in
[development.md](docs/development.md#7-edit-restart-and-keep-test-data) and
[demo-data.md](docs/demo-data.md#reruns-and-persistence). Do not run reset/rules suites against
an emulator someone is using for manual testing; use an isolated suite/ports.

### Backend verification

```bash
npm --prefix functions run check
npm --prefix functions run build

npm --prefix functions exec firebase -- emulators:exec --only firestore \
  "npm --prefix functions run test:rules" --project demo-split-the-bills

npm --prefix functions exec firebase -- emulators:exec --only auth,firestore,functions \
  "npm --prefix functions run test:emulator" --project demo-split-the-bills
```

Stop a manual suite first or use separate ports. The financial integration tests cover
authorization, idempotency, revisions, reversals, invitations, account deletion, and foreign
receipt create/update/delete behavior. Swift must independently consume the same calculation
fixtures rather than treating a passing TypeScript test as proof of the Swift port.

### Real Firebase and deployment

For cloud testing use a real staging project, configured Auth providers, Apple app registration,
App Check, deployed Functions, Firestore rules/indexes, and valid network access. Keep the
demo project as the repository's safe CLI default; pass a real project ID explicitly.
Backend deploy commands from this repository are:

```bash
npm --prefix functions run deploy:firebase -- --project YOUR_STAGING_PROJECT_ID --dry-run
npm --prefix functions run deploy:firebase -- --project YOUR_STAGING_PROJECT_ID
```

The project script's dry run prints a plan without contacting Firebase. Normal deployment
runs backend checks, then rules/indexes and Functions. A Git commit/push alone does not
deploy the backend. Provider enablement, billing, Apple signing, App Check registration and
Universal Link hosting are separate setup work. See [firebase-setup.md](docs/firebase-setup.md).
The Android registration instructions in that runbook must be replaced with Apple registration
for the new client; its backend deployment steps apply to both platforms.

## iOS acceptance checklist

### Calculation compatibility

- [ ] Swift passes every `moneyTextCases`, `cases`, `convertedCases`, `balanceCases`, and
  `repaymentCases` entry in shared/fixtures/splits-v1.json.
- [ ] Reject overprecision, overflow, duplicate/invalid IDs, invalid percentages/weights,
  mismatched exact totals, zero/negative totals, and non-conserved balances.
- [ ] Same allocations for every ordering of input participants; stable remainder ties.
- [ ] Correct JPY/MAD/KWD exponents, decimal comma/point entry, and timezone-independent dates.
- [ ] CHF 20/18/25, receipt 63, charge 780 MAD produces 247.62/222.86/309.52 MAD exactly.
- [ ] Zero source shares, tiny original totals, large charge totals, and safe-integer-boundary
  cases remain exact without rounded rates/percentages.
- [ ] Edits/removal reverse prior deltas; repayments have the correct direction.

### Product and backend parity

- [ ] All four tabs and nested routes work; cross-group navigation preserves the selected IDs.
- [ ] Email/password/reset, Google sign-in where configured, auth state, sign-out and account
  switching work without exposing another account's cached data or drafts.
- [ ] Group create/type/search/filter/sort/detail; owner management and archived history.
- [ ] All four split modes, participant inclusion/payer exclusion, notes, dates and category
  restoration, normal/foreign expense detail/edit/remove.
- [ ] Draft autosave, force-quit restoration, discard, revision comparison, original currency
  precision, bank charge, and unchanged-request retry identity survive.
- [ ] Two-account invitations: initial secret, safe listing, replay secretAlreadyIssued,
  redemption, capacity limits, revocation/expiry/exhaustion, and explicit participant linking.
- [ ] Full/partial/oversized repayment, detail/edit/delete, both simplification preferences,
  and coherent balance/reminder actions during listener updates.
- [ ] Notifications/read watermark, activity/chart filters and currency separation, search,
  friends, reminder review/share, help, CSV cancel/failure/success and formula protection.
- [ ] Permission rejection, offline cache, partial load, saving, timeout-after-commit retry,
  stale revision, removed record, and membership loss preserve useful state.
- [ ] Account deletion blocks missing transfers, handles stale ownership revision, transfers
  to existing members, preserves historical ledger, and clears local account data after success.
- [ ] Direct Firestore writes are denied; nonmembers/private collection reads are denied;
  callable SDK uses the correct project, region, Auth, and App Check.

### Native quality and release readiness

- [ ] Match both semantic palettes, dark balance hero, typography hierarchy, card shapes and
  component states against the current Android app, including original-price explanations.
- [ ] English/French/Spanish and System language, long names, VoiceOver, Dynamic Type,
  keyboard/safe-area behavior, compact phone/iPad and portrait/landscape are usable.
- [ ] App lock enable/disable requires authentication; foreground return and app-switcher
  privacy work; unread/lock preference failures do not weaken protection.
- [ ] Real staging: two-account ledger round-trip, App Check, Google callback, offline return,
  ownership deletion and Universal Links work on a device as well as simulator.
- [ ] Agree and record iOS deployment target, pinned SDK versions, bundle IDs, Apple team,
  signing, staging/production project IDs, hosted invitation domain, and privacy/support URLs.
- [ ] Review current Apple login-service/account-deletion submission requirements. Google
  parity alone does not settle iOS release eligibility; Sign in with Apple is not implemented
  here. See [Apple's login-services guidelines](https://developer.apple.com/app-store/review/guidelines/#login-services).
- [ ] Remove emulator/debug attestation paths from production configuration, verify actual
  backend deployment, and prepare App Store metadata/privacy declarations for the chosen SDKs.

This checklist is an implementation target, not a claim that an iOS build or the illustrative
Swift snippets have already passed tests. No iOS project currently exists in this repository.

## Source map and delivery decisions

### Repository references

| Source | Use during iOS implementation |
| --- | --- |
| [README.md](README.md) | Existing Android/backend setup and CHF/MAD example. |
| [SplitTheBillsApp.kt](app/src/main/java/com/dts/splitthebill/ui/SplitTheBillsApp.kt) | Main navigation, auth, Home/Groups/Activity/Profile, forms, record detail, visual components. |
| [FeatureScreens.kt](app/src/main/java/com/dts/splitthebill/ui/FeatureScreens.kt) | Search, notifications, reminders, friends, help, settings, pickers and repayment detail. |
| [FeatureComponents.kt](app/src/main/java/com/dts/splitthebill/ui/FeatureComponents.kt) | Shared feature cards, hero, notices, empty states and action buttons. |
| [SplitTheBillsViewModel.kt](app/src/main/java/com/dts/splitthebill/ui/SplitTheBillsViewModel.kt) | State/actions, routing, validation, drafts, conflicts, submission and account lifecycle. |
| [AppModels.kt](app/src/main/java/com/dts/splitthebill/domain/model/AppModels.kt) | Domain/editor model reference; distinguish wire DTOs from presentation objects. |
| [ExpenseSplits.kt](app/src/main/java/com/dts/splitthebill/ui/ExpenseSplits.kt) | UI decimal/basis-point conversion, receipt versus charge units, preview validation. |
| [GroupTools.kt](app/src/main/java/com/dts/splitthebill/ui/GroupTools.kt) | Currency totals, unsimplified plans, notification/reminder derivation, exact CSV behavior. |
| [TransactionFields.kt](app/src/main/java/com/dts/splitthebill/ui/TransactionFields.kt) | Currency code/name search with precision and calendar-only date selection. |
| [UiStrings.kt](app/src/main/java/com/dts/splitthebill/ui/UiStrings.kt) | Display formatting and localized activity/reminder labels. |
| [Theme sources](app/src/main/java/com/dts/splitthebill/ui/theme) | Authoritative light/dark colors, hero roles, shapes, configured typography. |
| [MainActivity.kt](app/src/main/java/com/dts/splitthebill/MainActivity.kt) | Android system integration reference: app lock, export, incoming invitations, deletion cleanup. |
| [FirebaseGroupsRepository.kt](app/src/main/java/com/dts/splitthebill/data/FirebaseGroupsRepository.kt) | Listener composition, Firestore decoding, request shape, ownership candidate reads. |
| [core/domain](core/domain/src/main/kotlin/com/dts/splitthebill/domain) | Android-free Kotlin calculation source. |
| [functions/src/domain](functions/src/domain) | Matching authoritative TypeScript algorithms. |
| [functions/src/backend](functions/src/backend) | Input validation, transactions, auth/roles, invitations, idempotency, account lifecycle. |
| [Shared contracts](shared/contracts/v1) | API version/region, callable manifest, currency codes and exponents. |
| [Shared fixtures](shared/fixtures/splits-v1.json) | Required cross-platform calculation expectations. |
| [Architecture](docs/architecture.md), [API](docs/api-v1.md), [schema](docs/firestore-schema.md), [calculations](docs/calculations-v1.md) | Normative engineering references; consult source for details omitted by a manifest. |
| [Existing iOS note](docs/ios-integration.md) | Concise platform-neutral integration constraints. |
| [Development](docs/development.md), [demo data](docs/demo-data.md), [Firebase setup](docs/firebase-setup.md) | Environment, test-data and deployment runbooks. |
| [Feature audit](docs/feature-audit.md), [release readiness](docs/release-readiness.md) | Historical implementation/testing notes; dates and test counts are snapshots, not current guarantees. |

### Decisions the new iOS project must supply

The product and backend rules above are defined. The iOS deployment target, package versions,
bundle identifiers, Apple developer team, concrete app architecture/storage library, actual
cloud project IDs, verified invitation domain, distribution configuration, additional Apple
authentication provider, and public privacy/support endpoints are not committed iOS assets.
Record these in the new Xcode project's configuration/documentation rather than inventing
values from Android settings. Do not create another database schema or relax security rules
just to make the iOS client connect.

When changing shared behavior, update both platforms, backend contracts, fixtures, and this
handoff together. For existing behavior, the current backend parser/calculation source and
shared fixtures resolve ambiguity; historical design mockups and milestone counts do not.
