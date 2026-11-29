# 3 Thymeleaf templates for Vietnamese lottery results

Files:
- `xsmb.html`: Northern lottery table (one prize-number list per prize row).
- `xsmt.html`: Central lottery table (dynamic number of station columns).
- `xsmn.html`: Southern lottery table (dynamic number of station columns).

No CSS or JavaScript is embedded. The tabs navigate to `/xsmb`, `/xsmt`, and `/xsmn`.

## Model attributes

### Shared attributes
- `drawDateDisplay`: formatted date string, e.g. `22/10/2026`.
- `resultStatus`: optional string, `PENDING` or `COMPLETED`.
- `updatedAtDisplay`: optional formatted last-update string.
- `sourceUrl`: optional trusted source URL.

### `xsmb.html`
Provide `prizes`, a list of objects with:
- `name`: e.g. `Giải Đặc biệt`, `Giải nhất`, `Giải nhì`, `Giải ba`, `Giải tư`, `Giải năm`, `Giải sáu`, `Giải bảy`.
- `numbers`: list of strings. Keep lottery numbers as strings so leading zeros are not lost.

Typical structure: DB 1 result (5 digits), G1 1 (5 digits), G2 2 (5 digits), G3 6 (5 digits), G4 4 (4 digits), G5 6 (4 digits), G6 3 (3 digits), G7 4 (2 digits).

### `xsmt.html` and `xsmn.html`
Provide:
- `stations`: ordered list of station objects with `name` (e.g. `Huế`, `Phú Yên`). The template renders one column per station, so it supports 2, 3, 4, or another number of stations without HTML changes.
- `prizeRows`: ordered list of prize-row objects with `name` (e.g. `Giải tám`, `Giải bảy`, `Giải sáu`, `Giải năm`, `Giải tư`, `Giải ba`, `Giải nhì`, `Giải nhất`, `Giải Đặc biệt`) and `resultsByStation`.
- `resultsByStation` must be a list of lists of strings. It must contain exactly one list for each item in `stations`, in the same order. For an unreported prize, use an empty list at that position to show `Đang cập nhật` while preserving table alignment.

Typical prize structure for Central/Southern results: DB 1 six-digit result, G1 1 five-digit, G2 1 five-digit, G3 2 five-digit, G4 7 five-digit, G5 1 four-digit, G6 3 four-digit, G7 1 three-digit, G8 1 two-digit. Keep all results as strings.

## Suggested routes

Map controller routes to templates:
- `GET /xsmb` -> `xsmb`
- `GET /xsmt` -> `xsmt`
- `GET /xsmn` -> `xsmn`

The HTML does not implement the controller, data retrieval, CSS, or client-side tab switching. The navigation links simply request these routes.
