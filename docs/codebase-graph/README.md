# Repository code graph

This folder keeps a reusable Graphify index of the repository's supported code files.

- [Interactive graph](../../graphify-out/graph.html)
- [Graph JSON](../../graphify-out/graph.json)
- [Graphify report](../../graphify-out/GRAPH_REPORT.md)

The 2026-12-27 refresh extracted **18,883 nodes** and clustered **32,001 edges** from the current working tree into **953 communities**. It includes the Worker, Android Kotlin, and web client; the installed Graphify build did not parse SQL because its optional `tree_sitter_sql` dependency is missing. Extraction and clustering were local; no source files or documentation were sent to a semantic service. Graphify generated an aggregated community visualization because the graph exceeded 5,000 nodes.

The graph is a navigation aid, not a complete architecture specification. Graphify skipped non-code files by design and could not classify Android manifests and some build/config files. `StockFragment.kt` and `split-payment-live.test.js` still have parser warnings. The graph was generated from the current working tree, which has uncommitted changes and local scratch files; treat those nodes as navigation-only.

The `graphify` command is available on the current development machine.

Useful verified paths: Worker `recordSale()` and the offline verifier both reach shared sale voucher and FIFO calculation functions; Graphify's callers lookup confirms `MainActivity.charge()` calls `LocalSalePostingRepository.post()` and `MainActivity.bill()` reaches local bill snapshot reconstruction and rendering before the legacy server fallback. Local sale history browsing and full encrypted daily archive/restore remain unwired. The graph is a source index, not proof of feature completeness.

## Refresh

With Graphify installed, run from the repository root:

```powershell
graphify update .
```

The no-label option keeps extraction and clustering local. Graphify rebuilds the graph outputs under `graphify-out/`.
