# ThirksLauncher repository instructions

- The owner approved an original launcher and accepted modest Home-button latency. Device changes still require the owner to carry them out or grant device access. Keep privileged helpers and persistent ADB outside the baseline.
- Keep this repository independent of ThirksIPTV. Use opt-in, versioned interfaces for any future integration.
- Target Fire TV Cube Gen 3 on Fire OS 7 / Android 9. Record exact firmware, remote model and upstream revisions. Separate owner observations, upstream reports, source inspection and local measurements.
- Preserve Amazon Home, system updates and remote recovery. Keep redirection opt-in and setup reversible. Avoid root, package disabling, update blocking, advertising, tracking, paid APIs and unnecessary background work.
- Use the minimum accessibility capabilities needed. Review and document special permissions and undo steps. Keep diagnostics local and free of window contents or unrelated app activity.
- Review licenses at pinned upstream revisions before importing code or assets. Preserve applicable notices and record provenance. Phase 1 imports no upstream material.
