# Navigation canonical — decision required, no bar redesign applied
Read fresh contexts/screenshots in Figma session 7388fb42-b6c7-4b93-98b0-26e8b42e93c1.

| Source frame | Source representation | Specific nodes/evidence |
| --- | --- | --- |
| Home 4:127 | Text glyph icons, 79px rectangular navigation background | 4:190 background; 4:191 Home, 4:193 list, 4:196 camera, 4:198 stats, 4:200 account |
| Transactions 4:203 | Text glyph icons, same legacy family | 4:255 background; 4:256 Home, 4:258 list, 4:261 camera, 4:263 stats, 4:265 account |
| Analytics 67:8 | SVG vector navigation | 67:125/126 camera body/lens; code variables imgVector53/54 use 93c3f.svg/99688.svg |
| Profile 77:1725 | SVG groups/vector navigation; purple active label | Source groups 67339.svg/447b2.svg/b43ab.svg/52bde.svg; inconsistent active color with Home |
| Inbox 79:3002 | SVG icons, floating camera, 9px labels | 79:3090 navigation; iconHome e31f6.svg/list 52880.svg/stats 3d9ef.svg/user 8f3e4.svg; Camera active |

Proposal for user decision: use the SVG family as canonical across all five tabs, with a single explicitly chosen active tint and shared accessible sizing. SVG geometry is independent of system font glyph rendering and is already used by MoneyLensBottomBar. Retain existing implementation until approved; do not claim its active pill/top corners/vertical placement match all source versions.

No navigation glyphs, mascot, selected colors or bar dimensions were changed in Group 4. All existing Group1–3 tab behavior retained. This decision does not block other frontend corrections.
