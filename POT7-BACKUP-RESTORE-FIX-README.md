# POT 7 JSON Backup / Restore Fix

- JSON backup now enumerates existing IndexedDB databases instead of assuming only two fixed database names.
- Every object store is exported with its key/value records, keyPath, autoIncrement and index definitions.
- Blob, ArrayBuffer and typed-array values are encoded and decoded for JSON transport.
- Restore recreates missing stores and restores records without deleting unrelated databases or localStorage keys.
- Older POT 7 V3/V4 JSON backups remain supported through the legacy restore path.

The supplied historical backup was already missing most section records at export time; this source update prevents future exports from silently omitting IndexedDB stores. It cannot reconstruct records that were absent from that older JSON file.
