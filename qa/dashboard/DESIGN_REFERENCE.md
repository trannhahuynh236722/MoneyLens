# Official Education design reference
File: https://www.figma.com/design/CmDmzWMP3cNRcMowllAMQH/MoneyLens-Android-UI-Education
Read via the second Education connection, session b9875783-edb4-4cc6-9b6d-290333d5f30a. No Figma writes.

High-fidelity design context plus inline screenshots:
- Home 4:127; Dark 2143:8.
- Statistics 67:8; Dark 2143:217.
- Account 77:1725; Dark 2143:344.
- Theme system 88:678; variable definitions for Home and Dark Statistics.
- Supporting calendar 67:135.
- Finance slice references: Budget 4:268, Wallets 73:1172, Categories 75:1339, Financial options 86:510; editor references 82:3793, 73:1243, 75:1462. Local implementation proceeded after the dashboard matrix passed; see ../finance/RESULTS.md.

Reference artboards: 390 x 844. Device validation: 360 x 780 and 390 x 844 dp at density 480.
Native system status and gesture bars use device insets rather than drawing the Figma 9:41/status artwork.
Font: existing bundled Manrope variable font.

Home: side margin21; header x25, greeting17, heading25; spending card348x151 radius24, amount30; quick icons45 radius14, labels11; weekly card348x153 radius22, cells38x44; recent rows348x63 radius17.
Statistics: margin22; heading24.2; mascot48; selector40; totals radius20, amount18.1; allocation card348x221 with donut100 +20 stroke; calendar row348x61; trend card348x122.
Account: margin20; heading27; profile350x130 radius24; mascot backdrop98, artwork87x92, gold dot18; headings17; finance rows53, settings rows48.

Current semantic tokens:
- Light gradient B8A9ED / F2E5F4 / FFFDF9; text292936/777890; cardFFFFFF; expense heroFCE8EF.
- Dark gradient453762/2B243F/191727; textF7F3FF/D4CCE4; card302B43; hero493243; summary rose422C3D; mint243B35; incomeA4E3BF; expenseFFB2C8.
- Shared primary E9ACBB; nav lightFFFFFF/dark211D32.
Home glyphs are literal text in the official Home frame; they are not replaced with unrelated Material icons.
Statistics/account use original bundled SVG icon layers and original PNG mascots.
All amounts, percentages, calendar dates, category proportions and trend bars come from local transactions; Figma demo values are never inserted.
Guest account variant intentionally replaces the Figma sample name/email with local-mode messaging.

Remaining comparison work at this checkpoint: final matrix screenshots, inspect static asset rendering and document residual differences. This file is design evidence, not a claim of pixel-perfect completion.
