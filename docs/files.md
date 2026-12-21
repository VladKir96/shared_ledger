# Import and export formats

Use **Settings → Import and export**. Android's document picker grants access to the selected files. Export one budget or all visible budgets, optionally within the selected reporting range. JSON includes account and category settings and recurring rules even when the date filter restricts the transaction set.

## Merge into a budget

1. Open **Settings → Import and export → Choose a file**. Select a SharedLedger JSON archive or a CSV file. For CSV, confirm the column mapping.
2. Choose a writable **Destination**. You can select an existing personal or shared budget, create a new personal budget, or create a new shared budget when signed in and online. Shared budget owners and editors can merge, and viewers have read-only access. An archive with several budgets uses **Restore backup as local budgets**. To merge one of those budgets, export it separately.
3. Review the transaction counts, account and category mappings, duplicate counts, and any warnings. Tap **Review and import**, then confirm.

Merge keeps the destination budget, its members, and its existing transactions, accounts, and categories. It first checks saved import mappings and stable IDs. It also checks the built-in category key. CSV names can match any of a category’s translations when the match is unique within the transaction type. Accounts must also match account type and currency. New records keep applicable source details, and existing accounts keep their opening balances. New merge budgets include the default catalog alongside imported entries. A uniquely matching legacy category in a new merge budget can fill the corresponding default slot while keeping its original name and metadata.

Stable transaction IDs and recurring occurrences make reimports safe. The preview flags an existing ID with different transaction details for review. Distinct transactions with the same amount and date can still be imported. The receipt links in the local database remember mappings after accounts or categories are renamed.

JSON preserves both legs of a transfer, original amounts and currencies, notes, and historical account conversions. If the destination budget uses a different base currency, its reporting conversion uses an applicable historical quote or stays pending. The original archive retains its reporting conversion. Imported membership and payer or creator IDs are ignored when merging.

A merge saves records and outbox entries together in Room. You can merge into an existing writable shared budget offline using the last known role. Cloud changes remain pending until Supabase accepts them. The import uploads in resumable batches of up to 50 records, with dependencies before transactions. Other members receive the changes through normal sync. Use **Settings → Cloud sync** to retry or review conflicts. An import conflict on an account, category, or rule pauses the remaining import until resolved.

Deploy the cloud migration from the linked repository before using shared imports.

```sh
supabase db push --dry-run --remote
supabase db push --remote
supabase migration list --remote
```

Verify migration `202611210002` appears on the remote. [Database migration guide](setup-guide.md#5-apply-and-verify-the-database-migrations)

## JSON backup and restore

The root object has `version`, `budgets`, and `rates`. Version 1 stores each budget as an object containing `budget`, `accounts`, `categories`, `entries`, `rules`, and `members`. Relationships use UUID strings. Dates use `YYYY-MM-DD`. Currency amounts and rates are decimal strings. Nullable rate fields represent pending conversion.

**Restore backup as local budgets** restores the original budget structure and IDs. Shared archives restore locally. Restoring the same archive skips existing transaction IDs and rule occurrences. Select a merge destination to add the records to a different budget. Restore keeps the existing version 1 format. Category records retain the existing `name` field as the original name and may include `defaultCategoryKey`, `originalLanguage`, and `localizedNames`. The optional names object uses `en`, `ru`, and `sr`. Built-in names ship with the app, so only overrides are stored there for a built-in category. An optional `localizedDescriptions` object uses the same keys for custom descriptions and built-in overrides. JSON without the new fields still opens, and its original names are used as fallbacks. Built-in examples are bundled with the app.

Cross-currency entries may include an optional `bankConversion` object with the source, confirmation timestamp, and date of the bank confirmation used for a suggestion. The existing amount and rate fields carry the original, account, and budget values. Older version 1 files and historical estimate metadata remain readable. A full backup restore preserves explicit bank confirmation. A merge preserves historical confirmation and amounts and excludes the copied observation from automatic suggestions in the destination.

Each budget may carry an optional `adjustments` array. A full JSON backup preserves each adjustment's signed native-currency amount, account ID, effective date and time zone, author, and note. A date-filtered export includes adjustments in the selected range. Restore and merge skip adjustments they have already imported. Use JSON to back up adjustments. CSV retains its ordinary transaction rows.

## CSV

CSV exports one transaction per row. Fields include the transaction ID, budget name, date, type, original amount and currency, account, the category name in the exporter's app language, note, budget conversion metadata, and transfer destination fields. The optional trailing `category_id` and `default_category_key` columns retain category identity when present. Existing CSV files without those columns are supported.

External CSV imports use a header row and a column-mapping dialog. Map at least `date` and `amount`. Dates must use `YYYY-MM-DD`. Type may be `INCOME` or `EXPENSE`. With no type column, positive amounts are income and negative amounts are expenses. Decimal points and decimal commas inside quoted fields are accepted. Map any available `id`, `currency`, `account`, `category`, and `note` columns. Rows containing unsupported types or invalid data are reported in the preview. SharedLedger reads the optional `category_id` and `default_category_key` headers automatically. If a translated name matches multiple categories of the same type and the CSV has no matching identifier, the import preview asks you to supply the intended `category_id` before merging.

An external row's ID is used for duplicate detection. Without source IDs, each occurrence of an identical row in the file gets its own stable ID. Reimporting the same CSV keeps those distinct purchases without adding them again. Use JSON to carry transfers and their relationships.

Use a full JSON backup to retain bank confirmation and rate-source metadata. CSV keeps its existing transaction columns.

Version 1 JSON also carries the optional `budgetRateConfirmedAt` timestamp alongside the existing budget amount, rate, rate date, and rate source. A full restore keeps the confirmation. A merge preserves the recorded manual valuation for matching budget currencies and leaves the destination’s default rates independent.

### Planning data in JSON backups

Full JSON exports include templates, spending limits, savings goals, contributions, payment schedules, and recorded occurrences visible to the exporting user. Previous JSON backups without planning data are still supported. A date-filtered export includes the planning definitions. A completed occurrence whose transaction falls outside that export is omitted, and a goal contribution keeps its amount if an excluded transfer link is removed. CSV continues to export ordinary transactions.

Restore a complete backup to keep the relationships together. When merging into another budget, the import preview can flag overlapping limits, mismatched budget currencies, or conflicting history. Payment assignments are cleared when moving to a different budget so an existing assignment cannot target an unrelated member.

Savings allocations are stored in the planning section of JSON backups with their goal, account, original currency, and amount. Converted legacy contributions carry their original history. Older JSON archives with contribution records can still be restored. Account-level totals for other members’ private goals are sync data and are excluded from exports.


Payment reminder offsets and time zones are included in native JSON. When merging to a different budget or restoring to a local-only budget, selected recipients and assignments from the original budget are cleared. The payment retains its reminder timing. The notification target becomes the owner of the destination budget. Template names are included in JSON. Older unnamed templates use their note or category as a starting name.
