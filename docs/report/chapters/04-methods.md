# Methods {#methods}

This chapter describes how we worked: the development process, the planning, the collaboration, and the technical approach.

## Development Process

The project followed an iterative process in sprints. Each sprint selected work from the backlog, implemented it on branches and merged it through pull requests.

We chose an agile process model instead of a plan-driven one such as the V-model or the waterfall model. We wanted to deliver working results in short iterations, collect feedback regularly and improve the project step by step. Short sprints allowed us to adapt the plan after each coaching.

Our process is based on Scrum [@scrumGuide2020], but it is not Scrum as the guide defines it. We kept the sprints and an ordered backlog, and adapted the rest to a student project with four members:

| Topic | Scrum Guide | This project |
|---|---|---|
| Backlog items | Does not prescribe the form of backlog items | Epics, user stories [@cohn2004userStories], enablers [@safeEnablers], tasks and spikes [@safeSpikes] |
| Product Backlog | One list, the single source of work | Epics in a backlog document, all other items as GitHub issues |
| Sprint | A fixed-length event of one month or less | A GitHub milestone that groups the issues of the sprint |
| Events | Sprint Planning, Daily Scrum, Sprint Review and Sprint Retrospective | One call per sprint that combines review and planning |
| Stakeholders | Inspect the result in the Sprint Review | The coaches review requirements and results in the coaching meetings |

: Differences from the Scrum Guide {#tbl:scrum-differences}

The added item types are common in agile practice. User stories describe a function from the view of a user [@cohn2004userStories]. Enablers, taken from the Scaled Agile Framework, are backlog items for technical work that supports later functions [@safeEnablers]. Spikes come from Extreme Programming and are short investigations that reduce the risk of a technical decision [@safeSpikes].

We learned this way of working by doing it. The first sprints were less structured. The conventions for branches, issues and the backlog were written in the first week of the project and changed several times in the following weeks, for example when enablers were added as a new kind of backlog item. User stories were used from the fourth sprint on. Automated checks on GitHub were added one component at a time, between October and November. With each change, the process became clearer and the work more predictable.

## Requirements and Planning

The work started with an analysis of the [project assignment](https://github.com/thomas-sartini/ble-booking-system/blob/main/docs/project/assignment.md). From it, we derived:

- a [requirements register](https://github.com/thomas-sartini/ble-booking-system/blob/main/docs/project/requirements.md) with functional and non-functional requirements, each with an ID, a priority and a version,
- a list of [expected results](https://github.com/thomas-sartini/ble-booking-system/blob/main/docs/project/expected-results.md), each with its source and a verification method,
- the [use cases](https://github.com/thomas-sartini/ble-booking-system/blob/main/docs/project/use-cases.md) for students, staff and admins.

The requirements were agreed with the stakeholders. A requirement changes only after a stakeholder review. The coaching on 10 December 2026 was such a review and led to version 2.0 of the register.

The [product backlog](https://github.com/thomas-sartini/ble-booking-system/blob/main/docs/project/product-backlog.md) has five kinds of items:

| Item | ID | Purpose | Maintained in |
|---|---|---|---|
| Epic | `EP-XX` | A large functional area, linked to its requirements | Backlog document |
| User story | `US-XX.YY` | Functionality that delivers value to a user | GitHub issue, listed in the backlog document |
| Enabler | `EN-XX.YY` | A technical outcome that supports functionality | GitHub issue |
| Task | `T-XXX` | Concrete work that can be done directly | GitHub issue |
| Spike | `T-XXX` | A time-boxed investigation with a documented result | GitHub issue |

: Backlog items {#tbl:backlog-items}

Tasks and spikes belong to a user story or an enabler, or directly to an epic. IDs are never reused. A sprint is a GitHub milestone, so the issues of a sprint are the issues of its milestone.

Spikes were used where a decision needed research before implementation, for example the choice of the terminal hardware and of the firmware stack.

\newpage

## Team Organization and Collaboration

We are four team members. Each of us was mainly responsible for one area, while documentation and reviews were shared:

| Area | Main responsibility |
|---|---|
| Backend and web app | Nicola Anghileri |
| Mobile app | Thomas Sartini |
| Terminal firmware and BLE protocol | Julian Hoffer |
| Terminal hardware | Oguzhan Akyol |

: Areas of responsibility {#tbl:responsibilities}

### Working Together

Responsibility for an area did not mean working alone. Where areas meet, we worked together:

- **Sprint meetings.** At the end of each sprint, we met in a call on Microsoft Teams. The call combined the sprint review and the sprint planning: each member showed the results of the sprint, and we then chose and assigned the work for the next sprint.
- **Shared interfaces.** The interfaces between the areas, such as the BLE protocol between app and terminal, were written as a draft by one of us and reviewed by the others. Open points were discussed until we agreed.
- **Decisions.** Decisions that affect several areas were recorded with their date, the alternatives that were rejected and their status, for example in the decision log kept with the BLE protocol during development, which remains in the Git history. A proposal counted as a decision only after we had accepted it together.
- **Reviews.** Every change was reviewed by another member before it was merged. Pull requests were usually merged by a member other than the author, so each area was regularly read by someone else.
- **Coaching.** The coaching meetings were used to present intermediate results and to agree changes to the requirements with the stakeholders.

### Workflow on GitHub

All work goes through the same workflow on GitHub:

1. Each piece of work starts from an assigned GitHub issue.
2. The developer creates a branch from `main`. Its name contains the kind of work, the GitHub username and the task ID, for example `docs/thomas-sartini/T-154-methods`.
3. Commits follow Conventional Commits [@conventionalCommits], for example `feat(terminal): implement secure BLE access protocol`.
4. A pull request merges the branch into `main`. Its description states the change and how it was checked. Nobody pushes directly to `main`.

The conventions for [issues](https://github.com/thomas-sartini/ble-booking-system/blob/main/.github/issue-convention.md), [branches](https://github.com/thomas-sartini/ble-booking-system/blob/main/.github/branch-convention.md) and [commits](https://github.com/thomas-sartini/ble-booking-system/blob/main/.github/commit-convention.md) are written down in the repository, together with a [contribution guide](https://github.com/thomas-sartini/ble-booking-system/blob/main/.github/CONTRIBUTING.md), so that every member works in the same way.

## Technical Approach

Four principles allowed the four areas to be developed in parallel and to be checked continuously:

- **Contracts first.** The interfaces between components were specified before they were implemented: the REST API between the apps and the backend, and the BLE protocol between the app and the terminal. Each side was then implemented against the same contract.
- **One shared reference.** For the BLE protocol, a reference implementation produces shared test data. The backend, the mobile app and the terminal check their implementations against it, long before they meet on real devices.
- **Hardware in steps.** The terminal hardware was built and tested part by part, and the complete loan flow was tested before Bluetooth was added.
- **Testing as part of the work.** Validation was not a separate phase at the end. The developer of a change wrote its tests in the same pull request, and the reviewer checked that the important cases were covered. GitHub runs the checks of a component on every pull request that changes it. Check-in and check-out were finally tested together, with a phone and the terminal. Each expected result names its verification method, so we could follow which results were already demonstrated.
