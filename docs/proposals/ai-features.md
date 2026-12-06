# Proposal: AI features for Tally

Status: working draft (task M2-02, 2026-12-06); not owner-approved (see issue #15). A proposal for the owner's batch
approval (owner decision on issue 490, comment 7352122080): nothing here is built, and nothing here changes
[the plan](../PLAN.md). Ideas the owner adopts become tasks, and a PLAN amendment, in a later PR.

## 1. Summary

* Today [PLAN section 1](../PLAN.md#1-decisions) says: *"AI at runtime: No AI code and no LLM or cloud AI calls
  (on-device ML Kit only if barcode scanning returns after v1)"*. Every idea below except I2 step 1 (which uses no
  AI) needs the owner to change that line (decision D1, section 8); the on-device ones need a smaller change than the
  cloud ones.
* The backend has no Cloud Functions and stays on Spark (OQ-38: no Blaze). So there is no place of our own to hide an
  API key or to enforce "whitelisted or paying users" server-side. Section 3 compares four routes; only two of them can
  enforce a gate, and both add a service outside Firebase or the Blaze plan.
* **Recommendation:** keep v1 (M1, M2, M6) free of AI. After v1, start with the **on-device** ideas (photo of a
  list, smarter paste), which need no key, no gate, no new processor and cost nothing. Add **cloud** ideas only
  behind a whitelist, through a small proxy that holds the key (route C), and only after the owner accepts a new
  processor in the privacy text. Leave paying users (Google Play Billing) until a Play production release is planned.

## 2. What constrains every idea

| Constraint | Source | Effect on AI features |
|---|---|---|
| No AI code, no LLM or cloud AI calls | PLAN section 1 | The owner decides whether to change it (D1) |
| Spark plan, no Cloud Functions, no Blaze | PLAN sections 1, 3.3; OQ-38 | No server code in Firebase; a key or gate needs another host (section 3) |
| App Check checks **device integrity only**, not the app | PLAN section 1 | It does not prove the app is unmodified, so a gate checked only in the app is a UI switch, not enforcement |
| No Analytics | PLAN section 1, privacy text section 2 | No usage measurement: cost and abuse are watched only through aggregate counters on the proxy and the provider's own dashboard, never per-user behaviour |
| Privacy text names every processor | [privacy-en](../privacy/privacy-en.md), [privacy-da](../privacy/privacy-da.md) sections 3, 4 | A cloud AI provider (and a proxy host) is a new processor and a new country in both texts and in Play Data safety |
| Free-tier quota is project-wide | PLAN section 3.3 | AI calls must not add Firestore reads or writes per call beyond a cached entitlement check |
| English and Danish | PLAN section 1 (i18n) | Prompts, output and every new string in `values/` and `values-da/`; model quality in Danish must be checked (section 6) |
| Whole-number domain | CLAUDE.md | AI output is parsed into the existing item model (name, "I have it", years) and validated by the existing domain rules |

## 3. How it would run: four routes

| Route | Key off the device? | Server-side gate? | Cost to the owner | New processor | Fits Spark? |
|---|---|---|---|---|---|
| A. On-device only | No key needed | Not needed (free) | None | None | Yes |
| B. Firebase AI Logic, Gemini Developer API free tier | Yes (Firebase holds it) | **No** | None within the free tier | Google (Gemini API) | Yes |
| C. Own proxy outside Firebase + a paid LLM API | Yes (proxy secret) | **Yes** | Tokens + proxy (free tier likely) | LLM provider + proxy host | Yes (Firebase unchanged) |
| D. Blaze + Cloud Functions | Yes (function secret) | **Yes** | Tokens + Blaze usage | LLM provider | **No**: reverses OQ-38 |

**A. On-device only.** ML Kit Text Recognition (OCR, Latin script, so Danish letters work) runs on the phone with a
bundled model. ML Kit's GenAI APIs (Gemini Nano: Prompt, Summarization, Rewriting) also run on the phone, but only on
a short list of recent devices (for example the Pixel 10 series for the Prompt API)[^genai], and Danish support is not
confirmed. Nothing leaves the phone, nothing is gated. A GenAI feature must hide itself on unsupported devices.

**B. Firebase AI Logic on Spark.** The app calls Gemini through Firebase's proxy; no key ships in the app. On Spark
only the Gemini Developer API provider is available, on its free tier[^ailogic]. Protection is App Check plus one
project-wide per-user rate limit (default 100 requests a minute)[^quota]. It cannot check a whitelist or a purchase,
and with device-integrity-only App Check a modified app can call it: route B is "everyone or no one". The free tier's
data-use terms (whether Google may use prompts to improve its products, and how that applies to users in the EEA) were
not readable from this session and must be checked before route B is chosen (owner action O3). Linking billing would
make the project Blaze and every call paid[^ailogic].

**C. Own proxy (recommended for cloud ideas).** A small HTTPS function on a host with a free tier (for example
Cloudflare Workers; the owner picks the host, D3) holds the LLM API key as a secret. For each request it:
1. verifies the Firebase ID token (a JWT signed by Google's public keys) and the App Check token;
2. checks the entitlement: an owner-written `entitlements/{uid}` document in Firestore (rules: no client read or
   write; the proxy reads it with a service account and caches it for an hour, so one read per user per hour), or
   later a verified Play purchase;
3. enforces the per-user daily cap and the input-size cap (section 5), keeping counters in the proxy's own store,
   not in Firestore, so the Spark write quota is untouched;
4. sends only the text the feature needs to a **paid** LLM API tier (no training on the data under the usual paid
   terms; to be checked for the chosen provider, O3) with a fixed prompt and a token limit, and returns the parsed
   result. It logs counts, never content.
The app shows the feature only when the proxy says the user is entitled; the proxy, not the app, is the gate.

**D. Blaze + Cloud Functions.** The Firebase-native version of C (callable functions see the user's auth and App
Check token). It reverses the "no Blaze" decision (OQ-38) for the whole project and puts every Firebase service on
pay-as-you-go. Listed for completeness; not recommended unless the owner reopens Blaze for other reasons (backups).

### 3.1 Gating: whitelist or paying users

* **Whitelist (recommended first):** the owner adds a uid to `entitlements/{uid}` in the Firebase console. Rules
  tests: deny every client read and write of that collection. No money flows, so there are no tax, refund or store
  obligations. Works for the GitHub APK and the Play build alike.
* **Paying users (later):** Google Play Billing (a subscription or one-time product). A purchase is only trustworthy
  once a server verifies the purchase token with the Google Play Developer API and follows renewals and refunds
  (real-time developer notifications), so it needs route C or D. It also needs a Play payments profile, VAT
  handling by Google as the merchant of record, prices in DKK and EUR, en and da store text, and a Play production
  release (today deferred, PLAN section 1). GitHub APK users may not be able to buy; to be checked (O4).

## 4. The ideas

Effort is counted in PRs of about 400 lines, after the route is in place. Route C itself (proxy, entitlement rules
with allow and deny tests, client wiring, kill switch) is about **3 PRs** once, plus owner set-up (section 8).

### I1. Photo of a list (on-device OCR)
* **Value:** turn a handwritten shopping list, a receipt or a page of a collector's catalogue into items in one step.
* **How:** CameraX or the photo picker → ML Kit Text Recognition on the phone → one candidate item per line → a
  review sheet where the user unticks lines before adding. Route A.
* **Cost:** none. **Privacy:** the photo and text never leave the phone. But ML Kit itself may send usage and
  performance metrics with device and app details and a per-installation id to Google (its data-disclosure
  page[^mlkit]), which the privacy text ("no analytics") and Play Data safety would have to cover (owner check O5,
  before I1 is built). **Effort:** 2 PRs (camera or picker, OCR adapter behind an interface
  with a fake in tests, review sheet). **Owner:** D1 (on-device ML Kit beyond barcodes), O5, camera permission wording.

### I2. Smart paste: many items at once
* **Value:** paste "milk, 2 eggs, rye bread" or a message from a partner and get three items.
* **How:** step 1 needs **no AI**: a deterministic splitter in `core/domain` (commas, new lines, bullets) with
  property tests. Step 2, only if step 1 is not enough: the Gemini Nano Prompt API on supported phones (route A) or
  the proxy (route C) to split free prose ("we need stuff for pancakes").
* **Cost:** step 1 none; step 2 on route C about 300 input and 150 output tokens a call. **Privacy:** step 2 on route
  C sends the pasted text. **Effort:** step 1 one PR; step 2 one more. **Owner:** D1 only for step 2, and O5 on route A.

### I3. Fill in a collection list
* **Value:** for collection lists, "add every book in this series" or "fill in the release years", which collectors
  otherwise type by hand (related to the pre-filled catalogue, stories section 8, *later*, Q1).
* **How:** route C; the model proposes titles and years, the user reviews each line; years go through the existing
  1900 to current-year + 50 validation. Models invent titles and years, so output is always a suggestion, marked as
  such, never written without review.
* **Cost:** about 200 input and 1,000 output tokens a call. **Privacy:** sends the list name and existing item
  names. **Effort:** 2 PRs. **Owner:** D1, D2, D3, accepting the accuracy risk in the UI wording.

### I4. Group a shopping list by aisle
* **Value:** a shop-order view (aisles and categories are *later*, Q4, stories section 8).
* **How:** classify each item name into a fixed set of about 12 categories (en and da names in resources). Route A
  where Gemini Nano exists, otherwise route C; results cached per item name on the device so each name is
  classified once. Needs the category feature itself first, which is a product decision.
* **Cost:** about 20 tokens an item, once. **Privacy:** item names. **Effort:** 1 PR after the category feature.
  **Owner:** D1, O5 on route A, and the product decision on categories (Q4).

### I5. Recipe to shopping list
* **Value:** paste a recipe and get its ingredients as items, merged into an open list (recipes are *later*, Q4).
* **How:** route C; pasted text only (fetching a URL would make the proxy a web fetcher, a larger abuse surface).
  Quantities stay in the item name, as v1 has no quantity field.
* **Cost:** about 1,500 input and 300 output tokens. **Privacy:** the pasted recipe. **Effort:** 1 PR on top of I2's
  review sheet. **Owner:** D1, D2, D3.

### I6. "Did you forget?" suggestions
* **Value:** suggest items that usually go with a list ("Weekend trip": charger, toothbrush), useful again when packing
  lists return (M3, M4).
* **How:** route A or C with the list name and current items; suggestions shown as chips the user taps to add.
* **Cost:** about 300 input and 100 output tokens. **Privacy:** list name and item names. **Effort:** 1 PR.
  **Owner:** D1, D2, O5 on route A; best decided together with the packing milestones.

### I7. Semantic duplicate hint
* **Value:** extend the "Already in this list" hint (OQ-11) to "Mælk" vs "milk" or "toilet paper" vs "loo roll".
* **How:** on-device only (route A); a cloud call per keystroke is too costly and too chatty for privacy.
* **Cost:** none. **Privacy:** stays on the phone. **Effort:** 1 PR. **Owner:** D1, O5. Low value for the effort;
  listed so the owner can drop it explicitly.

Not proposed: voice input (the system recognizer may send audio to Google, and typing is fast for short lists);
chat with your lists (a large prompt per call with every item, little value over search); translation of shared lists
(rare need, ML Kit Translation exists if it comes up).

## 5. Cost per user and abuse limits

Cost a user can cause in a month, on route C, is capped by design:
`cap per day × 30 × (input tokens × input price + output tokens × output price)`.
Prices were not readable from this session and change often[^price]; with an illustrative low-cost model at
$0.10 to $0.45 per million input tokens and $0.40 to $2.70 per million output tokens, a user at a cap of 20 calls a
day of I2 size (300 in, 150 out) costs about $0.05 to $0.32 a month; I3 at 10 calls a day about $0.13 to $0.84.
The owner checks the current price of the chosen model before D2.

Limits, all enforced by the proxy (route C) unless stated:
* per-user daily call cap (start at 20) and a per-user monthly token budget;
* input caps: 4,000 characters of text, 200 items per request; a fixed `max_tokens` on every call;
* a project-wide daily spend cap set at the provider (a hard limit, not only an alert), so a bug or a leaked token
  costs at most one day's cap;
* App Check and ID-token checks on every request; whitelist only, so an unknown account gets nothing;
* a kill switch: an `aiEnabled` field in the existing app config document (PLAN section 3; the owner edits it in
  the console) that hides the features, plus a proxy setting that refuses all calls;
* no content logs; only per-day counts per uid, deleted after 30 days at the latest.

Account deletion (Tally deletes accounts on the client, with no Cloud Functions): in-app deletion first calls a proxy
delete endpoint with the still-valid ID token, which removes that uid's counters, and then deletes the Auth account;
for deletion through the web page, the 30-day expiry is the fallback. A uid left in `entitlements/{uid}` gives no
access once its account is gone (no ID token can be issued for it), and the owner removes it when handling
deletions (O2).

Route B can only use its per-user requests-per-minute limit and App Check; no daily cap per user and no whitelist.

## 6. Privacy, English and Danish

* **What leaves the phone** (routes B, C only): the text the feature needs: pasted text, list names, item names. Never
  the email address, the household name or members' names. On a **shared** list, item names other members added
  would also be sent: the feature says so in its review sheet (en "Sends this list's item names to [provider]", da
  "Sender listens varenavne til [udbyder]").
* **Consent:** AI features are **off by default** and turned on per user in Account, like "Send crash reports"; the
  lawful basis is consent, as for crash reports (privacy text section 9).
* **Privacy text (en and da):** a new section, en "AI features (only if you turn them on)", da "AI-funktioner (kun
  hvis du slår dem til)" (as section 5 on crash reports): the provider and proxy host as processors (section 3),
  where they process data (section 4; likely the US), what is sent, that the provider does not train on it (only if
  the chosen paid terms say so, O3), retention, and how to turn it off; and in section 7 (deleting your account), that
  deletion removes the AI counters and that the person responsible removes the whitelist entry (section 5 above).
  Play Data safety:
  "App activity: other user-generated content", shared with a processor, optional. On-device features (I1, I7) need
  a sentence that the camera image and text stay on the phone, plus whatever ML Kit's own usage reporting to Google
  needs (O5).
* **No Analytics stays:** the counters in section 5 are for cost and abuse limits, not product measurement.
* **English and Danish:** prompts ask for output in the language of the input; every new string goes in both
  `values/` and `values-da/`; test fixtures include Danish lists ("rugbrød, mælk, æg"). Before any cloud idea is
  adopted, a check on 20 real Danish lists per idea decides whether the model is good enough; Gemini Nano's Danish
  support must be confirmed before any route A GenAI idea (OCR in I1 is not affected).

## 7. Suggested order (after v1)

1. I2 step 1 (no AI; could even be an M2 polish task if the owner wants, D5).
2. I1 (route A, on-device OCR).
3. Route C with the whitelist, then I3 and I5 for whitelisted users.
4. I4 and I6 with the categories and packing milestones.
5. Play Billing only when a Play production release is planned.

## 8. What the owner decides and provides

Decisions (one-way doors are marked):
* **D1:** change the PLAN "AI at runtime" line: (a) keep it, (b) allow on-device ML Kit and Gemini Nano only, or
  (c) also allow cloud LLM calls behind a whitelist. Recommendation: (b) now, (c) when route C is wanted.
* **D2:** which ideas to adopt, and the LLM provider for route C (the owner's choice; this proposal assumes none).
* **D3:** the route for cloud ideas (B, C or D) and, for C, the proxy host. Recommendation: C.
* **D4:** gating: whitelist only, or plan for Play Billing too. Paid products are a one-way door for users who pay.
* **D5:** timing: after v1 (recommended), or I2 step 1 in M2.

Owner actions (only if the matching decision says yes):
* **O1 (route C):** an account with the proxy host; an LLM API account on a paid tier with a hard monthly spend cap;
  a service account limited to reading `entitlements` (Firestore read role), stored as a proxy secret, never in the
  repo.
* **O2 (whitelist):** add and remove uids in the Firebase console, including the uid of a deleted account.
* **O3 (privacy):** read the chosen provider's data-use terms (training, retention, EEA) and approve the new privacy
  text in English and Danish before any tester has the feature.
* **O4 (Play Billing, later):** a Play payments profile, products and prices, and whether GitHub APK users can buy.
* **O5 (on-device, before I1 or any route A idea):** read ML Kit's data-disclosure page[^mlkit] and decide the privacy
  text and Play Data safety answers for its usage reporting (the "no analytics" sentence in privacy section 2).

[^genai]: https://developers.google.com/ml-kit/genai (device lists per API, checked 2026-12-06)
[^ailogic]: https://firebase.google.com/docs/ai-logic/faq-and-troubleshooting (Gemini Developer API "available on both
    the no-cost Spark pricing plan and the pay-as-you-go Blaze pricing plan"; the other provider always needs Blaze)
[^mlkit]: https://developers.google.com/ml-kit/android-data-disclosure (not opened from the session that wrote this;
    to be read by the owner, O5)
[^quota]: https://firebase.google.com/docs/ai-logic/quotas (per-user limit, project-wide, 100 requests a minute by
    default)
[^price]: https://ai.google.dev/gemini-api/docs/pricing and the chosen provider's own pricing page; not reachable
    from the session that wrote this, so the figures in section 5 are illustrative only
