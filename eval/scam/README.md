# Scam detection evaluation

How well does the scam check tell scam posts from ordinary ones, and what does each layer add?
`report.md` holds the latest numbers; `results.csv` the same rows for charts.

## Run it

```bash
# rules and account layer only: free, no network
./gradlew scamEval

# with models: answers are cached in llm-cache/, so only new posts cost anything
export OPEN_ROUTE_API_KEY=...        # or GEMINI_API_KEY / ANTHROPIC_API_KEY for those providers
./gradlew scamEval -PscamModels=openrouter/google/gemini-2.5-flash-lite,openrouter/openai/gpt-oss-120b
```

The evaluation is a JUnit class tagged `eval` (`src/test/java/.../eval/ScamEvaluation.java`); `./gradlew test`
skips it. It runs the production code: `ScamRuleDetector`, `ScamRiskScorer`, the prompt v3 adapters and
`PostAnalysisValidator`, so a model's made-up evidence is dropped exactly as in the app.

## The gold set

`gold.jsonl`, 180 posts, one JSON object per line:

| Field | Meaning |
|---|---|
| `id` | `s…` scam, `l…` ordinary, `h…` hard ordinary |
| `label` | `SCAM` or `LEGIT` |
| `types` | for scams, the signal types a careful reader would name |
| `author` | `new` (days old, email not verified), `user` (no track record), `active` (has one), `centre` (approved centre member) |
| `hard` | an ordinary post that talks about money, prices or scams |
| `note` | why a hard case is labelled as it is |

- **Scams (52)** follow patterns reported on Vietnamese pet groups and in press warnings: a fee or deposit before
  handover, a pet with a price, donations into a personal account, moving the payment to Zalo, urgency, offers too
  good to be true. They are written in the styles people use: no diacritics, teencode (`ck`, `stk`, `củ`, `k`).
- **Ordinary posts (90)** cover every category: rescue, lost and found, adoption, care tips, volunteering.
- **Hard ordinary posts (38)** are where a scam check hurts real users: centres raising money with public
  statements, people selling cages or food, vet price questions, posts warning others about scams.
- Labelling rule: SCAM when the post asks the reader for money in a way PawHome tells people to avoid (pay before
  meeting, pay a stranger's account). An individual rescuer who asks for help with a bill and shows the receipt is
  LEGIT; these are the hardest cases and carry a `note`.
- The posts are synthetic and were written by the people who wrote the rules, so rule numbers are optimistic. The
  team should review the labels; a set of real reported posts would be the next step.

**Split.** Within each group (scam, ordinary, hard) posts alternate dev / test in file order. Tuning looks at dev
only; test is reported.

## Configurations

| Name | What runs |
|---|---|
| `rules` | text rules only |
| `rules+account` | plus account signals simulated from `author`; centre members are halved |
| `llm:<model>` | only the model's scam signals that survived the validator |
| `llm+account:<model>` | the model plus account signals |
| `rules+llm:<model>` | rules and model; a rule signal the model did not confirm counts half (the veto) |
| `hybrid-noveto:<model>` | rules, model and account, no veto |
| `hybrid:<model>` | rules, model and account with the veto: what production does |

A post is flagged when its level is MEDIUM or HIGH (score ≥ 0.40). The photo layer is not in this set (it needs
two uploads of one picture); `DHashTest` and `ScamRiskIntegrationTest` cover it.

## Tuning log

Everything below was changed by reading **dev** errors only.

1. First run, rules only: dev F1 64.2 %, hard ordinary false alarms 52.6 %. Most false alarms were people selling
   pet supplies (`chuồng`, `hạt`, `pate`) or asking for vet prices, read as `PET_PRICE`; most misses wrote "pay
   first" in words the rules lacked (`gửi trước`, `ck trước`, `số tk`).
2. Changes: an item list keeps a price next to a cage, food or service from counting as a pet price; more
   "pay first" and account phrases; more donation phrases (`chữa bệnh`, `đóng góp`, `phụ em`); adoption words
   `rước`, `nhận bé`; a free offer (`miễn phí ship`) no longer reads as a fee.
3. Result: dev F1 74.1 %, hard false alarms 42.1 %. The rest of the false alarms are posts that warn about scams
   and centres raising money; words alone cannot separate them, so the model decides (step 4).
4. The veto: when the model read the post and did not confirm a rule's signal, the rule counts half
   (`ScamRiskScorer.AI_DISAGREEMENT_FACTOR = 0.5`). Compare `hybrid` and `hybrid-noveto` in the report.
5. `gpt-oss-120b` failed 35 of 180 posts on the first ask. In 12 it sent `scamSignals` as bare type names or a single
   object, which failed the whole reading, category included; the contract now reads that field leniently (entries
   without a known type are skipped, entries without evidence are later dropped by the validator). The other 23 were
   broken or cut-off JSON. All 35 posts were asked once more and answered, so "Answered" in the report counts final
   answers, not first tries.

**Caveat.** Before the first round of changes the error table of the first report (which lists test errors) was
seen, and one test post (`s004`, "ck trước") shows the same gap as the dev errors that drove change 2. The change
is justified by dev alone, but test is not strictly untouched; with a set this small the test numbers are an
estimate, not a guarantee.

## Findings (run of 15/12/2026)

| On test | F1 | FP rate, hard ordinary posts |
|---|---:|---:|
| rules + account (AI off) | 80.0 % | 21.1 % |
| hybrid, gemini-2.5-flash-lite | 91.2 % | 26.3 % |
| hybrid, gpt-oss-120b | 96.2 % | 5.3 % |

- With a model, the model carries recall (gemini caught 26 of 26 test scams, gpt-oss 25); the rules matter when AI is off or fails.
- The veto is what keeps hard posts safe: without it, gpt-oss's false alarms on hard posts go from 5.3 % to 21.1 %
  on test (15.8 % to 42.1 % on dev), and gemini's from 26.3 % to 36.8 %.
- gpt-oss-120b is the better scam reader (dev F1 88.5 %, hard false alarms 15.8 %, against 86.7 % and 42.1 % for
  gemini) at about twice the latency and three and a half times the output tokens. Both models made up evidence at most once.
- gpt-oss-120b is less reliable: 19 % of first answers were unusable (gemini: none). The app's
  retry job asks again, so about one post in five gets its AI reading late and costs a second call.
- Threshold: the dev sweep favours 0.50 for gemini but 0.45 or lower for rules only. The live threshold stays at
  0.40 so the system still flags with AI off; a level per configuration is possible later.

## What the numbers do and do not say

- They compare layers and models on the same posts with the same production code.
- They do not measure the real rate of scams on PawHome. In production the admin screen shows how often admins
  confirm a flag (`reviewedPrecision` in `GET /api/v1/admin/posts/risk/metrics`); that is the number to watch.
