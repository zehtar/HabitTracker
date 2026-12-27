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
