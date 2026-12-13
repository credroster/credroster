# Code style

How code in this repository is written, and the checks that hold it there. Most of it describes what the code already
does; the tools make it automatic.

```
mise run lint      # Checkstyle (Java), oxlint and Prettier (web app); CI runs the same
mise run format    # Prettier rewrites the web app's files
```

`.editorconfig` sets the basics for every editor: UTF-8, LF line endings, a final newline, no trailing whitespace,
4 spaces for Java and 2 for everything else.

## Everywhere

- **Plain names, small pieces.** A class or component does one thing, named for it. Prefer a short method with a
  clear name over a comment explaining a long one.
- **Comments say why**, not what: the decision, the constraint, the attack it stops. Every public class has a Javadoc
  (or TSDoc) sentence saying what it is for.
- **No values in logs, errors or audit entries.** Credential values, tokens, fingerprints and passwords never reach a
  log line, an exception message, an audit entry or a notification. Name the spec, the source and the account instead.
- **Messages people see are sentences** that say what to do: "Choose the identity the workload acts as.", not
  "identity required".
- **Examples use `example.com`**, `example-org/api` and `Example`, never "acme" or another made-up company, outside
  tests.

## Java

| Rule | Checked by |
|---|---|
| 4 spaces, no tabs; braces on every `if`, `for` and `while` | Checkstyle |
| Lines up to 120 characters; up to 150 for a long string, test fixture or URL | Checkstyle (150) |
| No star imports, no unused or duplicate imports | Checkstyle |
| `@Override` where it applies; `equals` with `hashCode`; no `==` on strings; no fall-through without a comment | Checkstyle |
| No empty `catch` unless the variable is named `ignored` or `expected` | Checkstyle |

The rules are in `server/config/checkstyle/checkstyle.xml`; `./gradlew checkstyleMain checkstyleTest` runs them.
There is no automatic formatter for Java: match the code around you.

Beyond what Checkstyle sees:

- **Records** for data (DTOs, entities, results); a `with...` method returns a changed copy.
- **One service per area** (`credential`, `source`, `workload`, ...), with the rules in it; controllers translate
  HTTP and call services. Constructor injection, `final` fields.
- **Errors** are `CredrosterException` (`invalid`, `notFound`, `forbidden`, `conflict`) with a message safe to show. A
  value someone may not see answers `404`, not `403`, so existence does not leak.
- **Every action is audited** with an `AuditAction`; a new one goes in `docs/guide/tasks/audit.md`, and
  `AuditCatalogueTest` checks it.
- **Outbound calls** go through `OutboundUrlGuard` and `SourceHttp`; never call an address from a token or a setting
  without them.
- **Tests** are integration tests against the API where behaviour is visible there (`ApiTestSupport`, a real
  Postgres), and unit tests for pure logic. Name them as sentences: `aStrangerIsRefused`.

## Web app (TypeScript, React)

| Rule | Checked by |
|---|---|
| Formatting: 120 characters, single quotes, semicolons, trailing commas | Prettier (`web/.prettierrc.json`) |
| `===`, not `==`; no unused variables (prefix `_` to keep one); no `console.log` | oxlint (`web/.oxlintrc.json`) |
| Hooks follow the rules of hooks; effects do not set state that can be derived | oxlint (`react-hooks`, `react`) |
| Types are sound | `pnpm typecheck` |

Beyond the tools:

- **List pages** have their main action top right (`PageHeader`); **every form is in a modal** (`FormModal`);
  **destructive actions are confirmed** (`ConfirmModal`).
- **API types** in `web/src/api/types.ts` mirror the server's DTOs field for field; hooks in `web/src/api/hooks.ts`
  wrap each call.
- **Tests** use Testing Library and query by role and visible text, the way a person finds things, with `mockApi`
  for the server.

## Documentation

- Plain, short sentences; tables for settings and states; say what is not built or not verified.
- A change people can see or configure updates its page in `docs/guide/`; a new setting goes in
  `docs/guide/configuration.md`.
- Lines up to 120 characters, except tables and code; bare URLs go in `<...>`. `mise run docs-check` checks this
  (markdownlint, `.markdownlint-cli2.jsonc`) and every relative link and anchor.

## Commits

Imperative subjects ("Add ...", "Fix ..."), and a body that says what changed and why.
