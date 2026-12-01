# Showcase usability implementation plan

> **For agentic workers:** Use superpowers:executing-plans. Inline execution and self-review follow the user's single-agent preference.

**Goal:** Make the existing M9 demo understandable to a first-time user.
**Architecture:** Existing LabApi and controller remain unchanged; present observed state through a guided React view and progressive disclosure.
**Tech Stack:** Existing React, TypeScript, Vite, Vitest/jsdom; no new dependencies.
**Spec:** [Design](../specs/2026-12-01-showcase-usability-design.md).

## Constraints and review focus

No computer use, no mock healthy data, no backend scope expansion, same feat/m9-showcase branch. Test empty/loading states, missing connection, stale nodes, Unknown/failed result, and completed manual actions being mistaken for complete demo. Preserve keyboard navigation, action deduplication and safe text rendering.

## Task 1: Guided experiment

Files: App.tsx, new Experiment.tsx and experimentModel.ts, LivePanels.tsx, App.test.tsx, new experimentModel.test.ts in quorum-dashboard/src.

- [x] Add failing tests for a single initial demo action, closed manual controls, plain-language role descriptions, strict complete-demo verdict and preserved unknown status.
- [x] Run tests and confirm intended failures.
- [x] Implement pure getDemoOutcome(state?: State), guide sections and node diagram, keeping the existing polling/action ownership.
- [x] Translate step IDs with fallback to raw titles, put detailed logs/history behind disclosure, keep original evidence accessible.
- [x] Pass behavioral tests including keyboard tabs and double-click guard.

## Task 2: Visual hierarchy and remaining pages

Files: tokens.css, styles.css, ChaosPanel.tsx, EvidencePanel.tsx.

- [x] Apply the compact design token system and responsive single-column fallback; focus and reduced motion.
- [x] Explain saved event replay and archived benchmarks in Russian without changing their provenance or verdicts.
- [x] Run full UI tests, TypeScript/build and formatting verification. Review actual rendered HTML semantics with jsdom, not a browser.

## Task 3: Delivery and evidence

- [x] Record user's successful access and usability rejection honestly in human-review.md.
- [x] Serve the new built assets on the existing local service without losing human-run evidence; verify Windows HTTP HTML/JS/CSS/API.
- [x] Update PROJECT_STATE/SHOWCASE with actual changes, checks and remaining human/remote gates.
- [x] Ask user for assessment of the working redesign; continue final project gates separately.

Ruling: proceed within the user's existing full-development authorization and current explicit redesign request; do not add approval pauses for routine layout choices. User chose dark technical style and accepted the result, then requested copy reduction. Self-review instead of delegated review follows the user's agent/context preference.
