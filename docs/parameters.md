# Card parameters

The Swagger page of a running instance (`/swagger-ui/index.html`) lists every parameter of every endpoint. This page covers what the cards share.

## Card options

`border`, `border_color`, `style` and `badge_font` are accepted by the card endpoints (`/api/stats`, `/api/streak`, `/api/langs`, `/api/graph`, `/api/music`, `/api/pin`, `/api/layout/*`, `/api/badge`, `/api/banner`, `/api/contrib`); `focus_top` only by `/api/langs`. Where a property is listed, a deploy can change the default without touching the README links.

| Parameter | Values | Default (property) | Effect |
| --- | --- | --- | --- |
| `border` | `true`, `false` | `false` (`stats.border.default`) | Draws the card outline; a `border_color` alone turns it on. Where the older `hide_border` is also accepted (not on `/api/badge`, `/api/layout/badges` or `/api/banner`), `border` takes precedence over it |
| `border_color` | hex without `#` | the theme or built-in border colour | Outline colour when the border is on |
| `style` | `soft`, `glass`, `crisp`, `classic` | `soft` (`stats.style.default`) | Corner radius, background texture and icon rendering. `classic` keeps the previous look |
| `badge_font` | `sans`, `rounded`, `mono` | the style's font (`stats.style.badge-font`) | Font of the green total and daily time badges |
| `focus_top` | `1` to `5` | `5` (`stats.weekly-focus.top`) | Languages listed in Weekly Focus in `real` mode; the rest is grouped as `Other` |

Weekly Focus shows the real WakaTime distribution by default (`stats.weekly-focus.default-mode=real`); data and config entries (`stats.weekly-focus.ignored`) and hidden languages are counted in the `Other` row. The previous modes stay available through the same property.

## Project banner

`/api/banner` draws a neutral banner: every value has a default and can be changed in the address.

| Parameter | Default | Effect |
| --- | --- | --- |
| `title`, `subtitle`, `tag` | `Project Title`, `Project subtitle`, `Project` | Texts |
| `icon` | `monogram` | Symbol: `monogram` (initials of the title), `none` or a badge icon name such as `java`; an unknown name draws none |
| `title_color` | `2f81f7` | Title, and the colour of the symbol and the tag unless set below |
| `text_color` | `c9d1d9` | Subtitle |
| `theme` | not set | Colour preset, see [Colour parameters](#colour-parameters) |
| `repo` | the title | Repository the banner is for, `name` or `owner/name`; it selects the banner theme |

Repositories whose name starts with `lumilivre` (upper or lower case) get the `lumilivre` theme: the book and the colour `762075`. The book is not drawn for any other repository; `icon=book` gives them the monogram. The showcase follows the same rule, using the name of its banner repository.

## Card time zones

Use `tz` with an IANA time zone ID, for example `/api/graph?username=example-user&tz=Europe/Lisbon`.
`/api/streak`, `/api/layout/stats`, and `/api/graph` use it for local dates. Missing or invalid values fall back to `app.timezone`, which defaults to `America/Sao_Paulo`.
`/api/stats` and `/api/langs` also accept `tz`. It does not change their output: lifetime and weekly totals use the reporting ranges of the upstream APIs.

## Colour parameters

Colours are hex values without `#` (3, 4, 6 or 8 digits; `typing` accepts only 3 or 6). An invalid value is ignored. Explicit parameters override the `theme` preset (`n33miaz`, `light`, `tokyonight`, `dracula`, `nord`), and a preset may set any name below. Routes are relative to `/api/`. Artwork (covers and their stand-ins, brand icons), the `style` highlights and shadows, and the diagnostic and access restricted images keep fixed colours.

| Parameter | Routes | Paints |
|---|---|---|
| `title_color` | card routes with titles | Titles |
| `text_color` | all card routes except `typing` | Text |
| `icon_color` | card routes with icons | Icons |
| `bg_color` | all card routes except `banner` and `typing` | Card background |
| `border_color` | all card routes except `typing` | Card border |
| `color` | `typing` | Typed text |
| `ring` | `stats`, `streak`, `layout/stats` | Rank ring and streak progress ring (default: title colour) |
| `rank_color` | `stats`, `layout/stats` | Rank letter (default: text colour) |
| `fire` | `streak`, `layout/stats` | Flame icon (default: title colour) |
| `fire_bg_color` | `streak`, `layout/stats` | Circle behind the flame (default: background colour) |
| `currStreakNum` | `streak`, `layout/stats` | Current streak number (default: title colour) |
| `sideNums` | `streak`, `layout/stats` | Side numbers of the streak card (default: title colour) |
| `sideLabels` | `streak`, `layout/stats` | Side labels of the streak card; the shown colour comes from label_color |
| `dates` | `streak`, `layout/stats` | Date ranges (default: text colour) |
| `label_color` | `stats`, `streak`, `layout/stats`, `langs` | Labels (default: text colour) |
| `value_color` | `stats`, `layout/stats`, `pin`, `layout/pins`, `layout/showcase`, `langs` | Values, pin footer text and language count (default: the element's usual colour) |
| `desc_color` | `pin`, `layout/pins`, `layout/showcase`, `langs` | Description, language shares and 'No Data' (default: text colour) |
| `badge_color` | `stats`, `streak`, `layout/stats`, `music` | Coding time badge; plays and period badges of the music card (default: 39d353) |
| `divider_color` | `streak`, `layout/stats`, `langs`, `music` | Column dividers (default: text colour) |
| `lang_color` | `pin`, `layout/pins`, `layout/showcase` | Language dot of a pin (default: language colour) |
| `lang_colors` | `langs` | Comma separated colours of the Most Used chart, by position |
| `focus_colors` | `langs` | Comma separated colours of the Weekly Focus chart, by position |
| `logo_color` | `banner`, `layout/showcase` | Banner logo or monogram (default: title colour) |
| `arrow_color` | `banner`, `layout/showcase` | Banner arrows (default: 39d353) |
| `tag_color` | `banner`, `layout/showcase` | Banner tag text (default: title colour) |
| `tag_bg_color` | `banner`, `layout/showcase` | Banner tag fill (default: title colour) |
| `tag_border_color` | `banner`, `layout/showcase` | Banner tag border (default: title colour) |
| `commits_color` | `graph` | Commits line, area and points (default: title colour) |
| `grid_color` | `graph` | Grid lines (default: title colour) |
| `hours_color` | `graph` | Coding time line (default: 39d353) |
| `overlap_point_color` | `graph` | Point where commits and coding time meet (default: ffffff) |
| `tooltip_bg_color` | `graph` | Tooltip fill (default: 0d1117) |
| `tooltip_border_color` | `graph` | Tooltip border (default: 30363d) |
| `tooltip_date_color` | `graph` | Tooltip date (default: c9d1d9) |
| `tooltip_text_color` | `graph` | Tooltip values (default: 8b949e) |
| `cursor_color` | `typing` | Cursor (default: text colour) |
| `levels` | `contrib` | Five comma separated colours, level 0 to 4 (default: the `scheme` colours) |
| `snake_color` | `contrib` | Snake (default: theme title colour, else f78166) |
