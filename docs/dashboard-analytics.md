# Dashboard analytics API

Both endpoints require the existing bearer token and use its subject as the user ID. Responses use the standard `CustomResponse` envelope. Neither endpoint accepts a user ID from the caller.

## `GET /api/v1/dashboard/overview`

Returns all-time settled donation totals (`donations`), the count of the user's non-cancelled campaigns, a campaign creation trend comparing the latest 30 Nigeria calendar days with the previous 30, the four newest visible campaigns, and three recent donation groups. A zero campaign trend is `null`.

Recent donations are grouped only when the same donor gave the same amount and currency to the same campaign on the same Nigeria calendar day. Each group returns the sum, count, and most recent creation time. The query groups in MySQL before its `LIMIT 3`, so a page boundary cannot split a group.

## `GET /api/v1/dashboard/fundraising?days=90`

`days` accepts 7, 30, or 90; the default is 90. Returns settled gross donations to the user's campaigns as Nigeria calendar-day buckets, with exact decimal `amount`, `count`, `total`, and `max`. The 90-day series combines five days per bucket, producing 18 bars. Empty periods still return zero-valued buckets. The final bucket ends at request time.

Both queries scope donations through the campaign creator and include settled payments only. The database stores `created_at` in UTC; day grouping shifts it by one hour for Nigeria time. The dashboard's available earnings remains served by `/api/v1/earnings` because it is a ledger balance, independent of fundraising history.
