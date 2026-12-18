# Branch Convention

Create one short-lived branch for one logical change.

For implementation work linked to a GitHub Task or Spike, use:

```text
<kind>/<collaborator>/<task-id>-<short-description>
```

For documentation changes that do not require a GitHub Task or Spike, use:

```text
docs/<collaborator>/<short-description>
```

Use the collaborator's GitHub username in lowercase (for example, `thomas` or `alex`) so the owner is clear.

For task-based branches, include the globally unique task ID (`T-101`). The User Story ID stays in the backlog and is not used in the branch name.

| Kind | Example | Use for |
|:--|:--|:--|
| `feature` | `feature/thomas/T-101-user-registration` | A user-facing feature |
| `fix` | `fix/alex/T-205-overlapping-bookings` | A bug fix |
| `test` | `test/thomas/T-206-mobile-test-foundation` | Test setup, new tests, or improvements to existing tests |
| `docs` | `docs/thomas/documentation-outline` | Technical, academic, or project documentation, with or without a Task |
| `refactor` | `refactor/alex/T-408-booking-service` | Behaviour-preserving code work |
| `chore` | `chore/thomas/T-509-update-dependencies` | Maintenance |

## Documentation branches

Documentation-only changes may be made without creating a GitHub Task or Spike first when the work is not tracked by an Issue.

Use:

```text
docs/<collaborator>/<short-description>
```

Examples:

```text
docs/thomas/update-requirements
docs/alex/define-expected-results
docs/thomas/documentation-outline
docs/alex/update-user-guide
```

Use a task-based branch instead when the documentation work is tracked by a GitHub Issue:

```text
docs/thomas/T-015-refine-product-backlog
docs/thomas/T-307-report-structure
```

Documentation branches are intended for technical, academic, or project documentation. This includes report chapters, documentation structure, and the files under `docs/project/`, such as requirements, expected results, epics, and the backlog. Do not create a Task solely to name a documentation branch.

Use lowercase English words in the description, separated by hyphens. Do not use spaces, underscores, dates, or vague descriptions such as `changes` or `updates`.

For task-based branches, keep the exact uppercase `T-101` format.

The collaborator segment is the only place for a person's username. Branch kinds and commit types serve different purposes: a `feature/` branch may contain `feat`, `test`, and `docs` commits.

**Never push directly to `main`.** Push only your working branch and open a pull request targeting `main`, including for documentation or urgent fixes.
