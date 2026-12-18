# Decision report

The HTML page where the person decides the findings of [adopt.md](adopt.md), steps 3 to 6, and copies the decisions back to you.
Build it for the first check with findings, and regenerate it after each batch of fixes.

Write it to `build/futured-lint/report.html`, one file with its styles and scripts inline and no network requests, and give the person its path.
A small inline highlighter for Kotlin, Swift, YAML and XML keywords, strings and comments is enough.

## The top of the page

- The number of findings, and how many are fixed, in a baseline and still open.
- The number of decisions made and still open, and a progress bar.
- A **Copy decisions** button: it copies every decision and comment in the [format below](#copied-decisions).

## One section per rule

Group the findings by rule, the rules with the most findings first. Each section shows:

- The tool and the rule, such as `detekt` `MaxLineLength`, and its number of findings.
- Why the rule reports it, in one or two sentences.
- The fix you recommend.
- Examples, each with its file path and line, and the code around it with the line highlighted: enough lines to decide, usually 3 to 5 on each side.
- A fixed finding is shown as fixed, a finding in a baseline is marked **in baseline**.

## Scope of a decision

Pick the scope for each rule:

- **One decision for the rule**, when one fix fits every finding, such as formatting, naming, `MaxLineLength` or `class-signature`.
  Show two or three examples that differ, such as a long line of code and a long comment, and list the rest under an expander.
  The decision covers every finding of the rule.
- **One decision per finding**, when the fix depends on the code around it, such as a suppression without a reason, a TODO without a ticket,
  `TooManyFunctions`, `LongMethod`, `DecisionComplexMethod` or a Konsist rule. Show every finding, each with its own decision.

## Choices

Each decision offers:

- **Fix**: you fix the rule's findings, or this finding.
- **Leave to the baseline**: detekt and SwiftLint only. The finding stays in the code and in the baseline.
- **Switch the rule off**: a config change for the whole project, in `config/lint-overrides.yml`, `.editorconfig` or `.swiftlint.yml`.
  Label it so, also on a decision per finding.
- **Comment**: free text, alone or with a choice. The reason of an override or a suppression comes from here.

A decision with no choice and no comment is open. Fix only what the person chose to fix.

The page keeps its choices in `localStorage` under the IDs below, so reloading it loses nothing.
When you regenerate it, show the decisions you already received as made.

## Copied decisions

A JSON array, one object per decision that has a choice or a comment:

```json
[
  { "id": "detekt:MaxLineLength", "choice": "fix", "comment": "" },
  { "id": "detekt:ForbiddenComment@shared/data/src/commonMain/kotlin/app/Cart.kt:42", "choice": "comment", "comment": "Ticket KMP-1234" }
]
```

- `id` is `<tool>:<rule>` for a decision for the rule, and `<tool>:<rule>@<path>:<line>` for a decision per finding, the path from the repository root.
  The tool is `ktlint`, `detekt`, `konsist` or `swiftlint`, the rule as the tool names it.
- `choice` is `fix`, `baseline`, `off` or `comment`.

Before you act on pasted decisions, match each `id` to the report. Ask about an `id` that matches nothing, such as a line that moved after a fix.
