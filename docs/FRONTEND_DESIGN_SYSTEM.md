# HealthBridge frontend design system

HealthBridge uses public pages for entry and provider discovery, and role workspaces for clinical, research and administrative tasks. Each workspace gives its primary task a prominent action and displays the relevant API states. Insurance estimates use explicit simulation labels. Verified researchers can access proposals and aggregate analytics. Patients see research invitations and equally prominent grant and decline actions.

## Foundations

| Token | Value | Application |
| --- | --- | --- |
| `--ink` | `#0f172a` | Headings and primary text |
| `--secondary`, `--muted` | `#475569`, `#64748b` | Supporting text and metadata |
| `--teal`, `--teal-dark`, `--wash` | `#0f766e`, `#105a53`, `#e9f5f1` | Primary actions, focus outlines, and selected or subtle surfaces |
| `--page`, `--surface` | `#f8fafc`, `#ffffff` | Workspace backdrop and content surfaces |
| `--line`, `--control-line` | `#e2e8f0`, `#78899c` | Dividers and form control boundaries |
| `--success`, `--warning`, `--danger`, `--info` | `#16613b`, `#8a490e`, `#a62929`, `#234f96` | Semantic text colors paired with readable status labels |

Manrope Variable covers the public pages, forms, headings and operational text. Control gaps typically range from `.35rem` to `.75rem`, with `1rem` between related cards and fluid page gutters. The base surface radius is `10px`. Dialogs use the stronger elevation token. Lucide supplies consistent navigation and action icons.

## Components and accessibility

- `Brand`, `WorkspaceShell`, `PageHeader`, and `SectionHeader` provide the route and heading structure. Use one primary page heading, a current-page indicator, and navigation that reflects the signed-in role.
- `Button` and `IconButton` cover primary, outline, quiet, and destructive actions. Give icon controls explicit accessible labels. Use links for destinations and buttons for actions.
- `StatusBadge`, `MetricCard`, `EmptyState`, `ErrorState`, `LoadingState`, and `Pagination` present data and feedback consistently. Status labels carry meaning alongside color. Loading and failure messages have appropriate live roles.
- `ActionForm` shares submission, pending and feedback behavior. Keep visible labels and native control validation where possible. Use `SuccessToast` for short confirmations and keep validation errors close to the affected form. Use `Dialog` and `ConfirmationDialog` for contextual or sensitive actions. Native dialog behavior keeps focus inside the open modal, closes on Escape, and returns focus to the trigger.
- Keyboard users have a skip link, native interactive controls and visible focus outlines. Decorative icons are hidden from assistive technology. The stylesheet respects reduced-motion preferences.

## Layout and performance

The public shell, navigation and workspace main area use the available width. A shared `--page-gutter` token is 16px below 640px, 20px from 640px, 24px from 1024px and 32px from 1536px. The workspace has a 248px rail (72px collapsed), a sticky account header and a fluid content column. At `62rem` the rail becomes a drawer. Dashboard metrics and sections respond to the content column's actual width, using two metric columns at 760px or less, stacking dashboard panels at 660px or less, and showing all four patient overview panels in one row when the content column reaches 1900px. Provider discovery uses a 272px filter rail and 24px gap, with responsive result-card columns and a filter drawer at available widths of 760px or less. At `52rem` appointment review stacks, and at `47rem` profile columns stack. Authentication, dialogs, settings forms, document previews and focused confirmation tasks retain sensible reading widths. Table wrappers contain their horizontal scroll when data columns need additional space.

React Router loads the public site, directory and workspace independently. Workspace feature modules load when visited. API pages and search results use TanStack Query and server pagination where supported. Fonts are hosted with the app and SVG icons are imported individually. The landing search deep-links to the live provider directory and the authentication panel explains synthetic-data use. Profile initials and functional icons are the default visual treatment. Browser audit procedures are in the [verification guide](TESTING.md).

Research uses the existing step indicator, shell, status badges and native dialogs. Count-band charts pair each bar with its readable band. Suppressed dimensions show an explanatory empty state. Consent choices begin unchecked, and the receipt presents the scope, timestamps and activity.
