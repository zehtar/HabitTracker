# Future Work

This document tracks improvements that are worth considering but are intentionally deferred.
These items are not current commitments and do not need to be implemented unless they become relevant.

[Русская версия](FUTURE_WORK.md)

## Functional improvements

- [ ] **Pause date logic**
  - Review places where pause calculations use `LocalDate.now()` instead of the date selected in the UI.
  - Make pause-related state consistent when viewing past or future dates.
  - Priority: low for now; pauses are rarely used.

- [ ] **Reminder repeat types**
  - Review reminder scheduling and make sure every supported `repeatType` is handled correctly.
  - Verify that actual notification behavior matches the user's selected repeat settings.

- [ ] **Widget synchronization**
  - Audit all data-changing operations and ensure they trigger a widget refresh when needed.
  - Check the update chain for cases where a refresh can be skipped or interrupted.
  - Verify that the widget does not display stale data after changes.

## Quality and maintainability

- [ ] **Automated tests**
  - Add focused tests for pause logic, reminder scheduling, widget-related data updates, and backup/restore.
  - Prioritize regression tests around data integrity.

- [ ] **Repository and BackupManager refactoring**
  - Review oversized classes and split responsibilities only where this improves clarity and maintainability.
  - Avoid architectural changes for their own sake; preserve the current Compose → ViewModel → Repository → Room structure.

- [ ] **Gradle cleanup and release optimization**
  - Remove redundant Gradle configuration.
  - Review release build settings and enable appropriate optimization where safe.
  - Verify release builds after configuration changes.

## Current policy

The items above are deferred technical debt, not known data-loss emergencies.
The backup/restore improvements and removal of Room's destructive migration fallback have been addressed separately.
Revisit this list when working on the related features or preparing a broader maintenance pass.


# Product Development Ideas

This section collects product ideas identified while using HabitTracker. It is a provisional roadmap: items have no fixed deadlines and should be refined before implementation.

## 1. Weekly plans and outcome evaluation

- [ ] **Expanded weekly-plan statistics** — show planned versus actual workload, completion percentage, changes compared with previous weeks, and historical results.
- [ ] **Configurable completion thresholds** — let users define rating bands (for example, “acceptable”, “good”, and “excellent”), so completing a smaller number of important tasks is not automatically presented as failure. Always retain and display the raw completion percentage; threshold-based ratings are an additional interpretation, not a replacement for the data.
- [ ] **Plan deviation and weekly self-assessment** — show the difference between planned and actual results and let users rate the week themselves, optionally adding a comment.
- [ ] **Category analytics** — analyze time, completion counts, and plan results by category; show distributions and weekly/monthly trends.

## 2. Time tracking and effort estimation

- [ ] **Work sessions with start and end actions** — allow users to start/stop a session, associate it with a habit or category, track pauses, and correct mistakenly recorded time.
- [ ] **Automatic time-based KPIs** — use work sessions to calculate daily/weekly work time, time per category, and progress toward time targets.
- [ ] **Task effort parameter** — an optional estimate of difficulty/effort (for example, a 1–5 scale). Later, planned and actual effort can be stored separately to compare estimates with experience.
- [ ] **More calendar activity levels** — expand the intensity levels for tracked time. Thresholds should ideally be configurable because meaningful ranges depend on the category and user.

## 3. Planning automation

- [ ] **Automatic weekly-plan generation** — suggest task volume and targets based on habits, frequency, priorities, and available history. Users must be able to review and edit the proposal before saving.
- [ ] **Gradual improvement of auto-planning** — eventually use actual completion, tracked time, and effort estimates to make suggestions more realistic. Do not start by generating a rigid hour-by-hour schedule.

## 4. Widgets and additional trackers

- [ ] **Category and weekly-activity widget** — a separate Android widget showing weekly progress, activity in selected categories, and (once available) a concise plan overview. Provide compact and expanded layouts.
- [ ] **Sleep chart** — manually track bedtime, wake-up time, sleep duration, and regularity. Keep this optional rather than turning the app into a full medical/health tracker.

## 5. Reporting and ChatGPT integration

- [ ] **Monthly analytics report** — summarize tracked time, habit and plan completion, category distribution, trends, and deviations from targets.
- [ ] **ChatGPT report interpretation** — after integration is available, provide aggregated data for trend analysis, recurring-issue detection, and suggestions for the next month. Conclusions must be grounded in the app's actual data.

## Suggested implementation order

1. Strengthen weekly plans first: statistics, thresholds, deviations, self-assessment, and category analytics.
2. Add work sessions and effort estimation next; these provide a stronger foundation for actual-activity data.
3. Then develop automatic plan generation and user correction.
4. Use the resulting analytics to add the category widget and expanded calendar levels; the sleep chart can be developed independently.
5. Develop monthly reports and AI-assisted interpretation after ChatGPT integration.

## General principles

- Keep raw factual data separate from ratings and interpretations.
- Do not make effort estimates or manual ratings mandatory for every entry.
- Keep automatic suggestions editable by the user.
- Avoid duplicating data across plans, habits, and time tracking; define separate entities and relationships before implementation.
- Preserve the app's simple existing architecture and introduce complexity only when needed.
