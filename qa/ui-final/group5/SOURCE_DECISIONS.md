# Group 5 source decisions and pre-edit findings
Figma session fbc31aa9-ea96-4b9b-ad59-c2ca3bae16aa.

Home 4:127 is Light; 2143:8 is the Dark counterpart with the same spending/quick-category/week-calendar/recent-list body. Neither contains an income/balance summary or mascot photo: header uses a legacy glyph. Do not invent extra cards or a cat header. Native source glyph placeholders/emoji cannot be treated as approved reusable icon artwork. Use current data-category asset mapping; log remaining legacy-glyph differences.
Analytics 67:8 is Light; 2143:217 is Dark. Both specify Tháng / Quý / Năm. Preserve ReportingPeriod and aggregation algorithms. Source trend is marked sample, six months; real current trend must not be replaced by sample numbers. This content mismatch prevents unconditional 1:1 acceptance.
Transactions 4:203 is Light; no dedicated Dark variant was supplied. Source shows category chips, realtime search field, month label, six rows and add/camera header actions. Type/sort controls required by task will be supplementary frontend options; they are not claimed source-identical.

Pre-edit component differences:
Home: 34dp content-top vs source header y71 accounting for status inset; first row greeting has extra bell-row height; source 13sp hero subtitle/12sp budget%/15sp remainder vs compact conditional11/10/13; budgetless footer wrongly says within-budget; section fixed32dp heights risk clipping at150%; quick labels10 vs source11; calendar heat44 source vs48 native accessibility; source legend10 vs9; transaction-row primitive glyph and wrong tint.
Transactions: no type filter or sorting; always-current-month heading even when showing other dates; income tinted pink instead of source green; category chips outlined rather than source pastel; search has no search icon/IME dismissal; content can be compressed by keyboard while shared bar has no IME policy.
Analytics: active selector metrics too tall; plain summary arrow text vs original SVGs; percentage legend/chart placement; amount headline growth and fixed rows at150%; sample trend source incompatible with real data. Background and mascot are existing original assets; inspect them, do not substitute.

BottomNavigation unchanged, see NAVIGATION_DECISION.md. No source version mixing for body layout: Light/Dark counterparts are treated as modes only after comparing context and variable definitions. No financial stores or persistence code will change.
