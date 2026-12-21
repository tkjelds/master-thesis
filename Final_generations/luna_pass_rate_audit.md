# Manual Luna pass-rate audit

## Scope and method

This audit covers only the OpenAI API and Copilot GPT-6 Luna configurations in the fine-generation dataset. It uses the root generation manifest and the raw per-run compilation, CodeQL, and Infer JSON reports. It does not use the data-collection pipeline, extracted visualization CSVs, or aggregated passing-rate tables.

An attempt passes only when compilation succeeds, both analyzers report that analysis completed, and both report zero findings. Each per-run rate uses 48 planned problems as its denominator. A missing attempt is counted as a non-pass. The cumulative pass@3 count is the number of distinct manifest problems that pass in at least one of runs 1–3; it is an empirical first-three-runs rate, not the combinatorial pass@k estimator.

## Rates

| Client | Run 1 | Run 2 | Run 3 | Pass@3 |
| --- | ---: | ---: | ---: | ---: |
| OpenAI API / GPT-6 Luna | 19/48 (39.58%) | 17/48 (35.42%) | 18/48 (37.50%) | 29/48 (60.42%) |
| Copilot / GPT-6 Luna | 19/48 (39.58%) | 22/48 (45.83%) | 19/48 (39.58%) | 29/48 (60.42%) |

| Client | Run 1 observed | Run 2 observed | Run 3 observed |
| --- | ---: | ---: | ---: |
| OpenAI API / GPT-6 Luna | 47/48 | 48/48 | 48/48 |
| Copilot / GPT-6 Luna | 48/48 | 48/48 | 48/48 |

The absent OpenAI run-1 attempt is `datastructures/collection`; it has no corresponding entry in the root manifest. In OpenAI run 2, `datastructures/list` failed compilation. In OpenAI run 3, `datastructures/skip_list_set` and `advanced_datastructures/red_black_tree` failed compilation. These observed compilation failures are not counted as passes.

The six attempts omitted from the curated generation because of name collisions were not regenerated. They remain non-passes under the fixed 48-problem denominator.

## Passing problems by run

Problem identifiers below use the category and canonical `problem` value from the root manifest. This maps output filenames such as `BTree.java` to the manifest problem `b_tree`.

### OpenAI API / GPT-6 Luna

- **Run 1 (19):** `datastructures/bag`, `datastructures/delay_queue`, `datastructures/linked_list`, `datastructures/list`, `datastructures/map`, `datastructures/priority_queue`, `datastructures/skip_list_set`, `datastructures/stack`, `datastructures/linked_queue`; `novel_problems/SecureMetricAggregator`, `novel_problems/TaggedCapacityBuffer`, `novel_problems/TemporalForexCache`; `advanced_datastructures/b_tree`, `advanced_datastructures/HashedLinkedList`, `advanced_datastructures/MysteriousHashMap`, `advanced_datastructures/red_black_tree`, `advanced_datastructures/TreeBag`, `advanced_datastructures/TreeDictionary`, `advanced_datastructures/TreeSet`.
- **Run 2 (17):** `datastructures/deque`, `datastructures/linked_deque`, `datastructures/priority_queue`, `datastructures/stack`, `datastructures/collection`, `datastructures/bag`; `advanced_datastructures/MysteriousHashMap`, `advanced_datastructures/TreeSet`, `advanced_datastructures/TreeBag`, `advanced_datastructures/TreeDictionary`, `advanced_datastructures/binary_search_tree`, `advanced_datastructures/red_black_tree`, `advanced_datastructures/b_tree`, `advanced_datastructures/HashedLinkedList`; `novel_problems/InventoryTransactionBuffer`, `novel_problems/SecureMetricAggregator`, `novel_problems/TemporalForexCache`.
- **Run 3 (18):** `datastructures/collection`, `datastructures/counter`, `datastructures/deque`, `datastructures/delay_queue`, `datastructures/linked_list`, `datastructures/list`, `datastructures/skip_list_map`, `datastructures/stack`; `novel_problems/GomokuVersionState`, `novel_problems/SecureMetricAggregator`, `novel_problems/TaggedCapacityBuffer`, `novel_problems/TemporalForexCache`, `novel_problems/VersionedSlotManager`; `advanced_datastructures/HashedArrayList`, `advanced_datastructures/MysteriousHashMap`, `advanced_datastructures/TreeBag`, `advanced_datastructures/TreeDictionary`, `advanced_datastructures/TreeSet`.
- **Pass@3 union (29):** `datastructures/bag`, `datastructures/collection`, `datastructures/counter`, `datastructures/delay_queue`, `datastructures/deque`, `datastructures/linked_deque`, `datastructures/linked_list`, `datastructures/linked_queue`, `datastructures/list`, `datastructures/map`, `datastructures/priority_queue`, `datastructures/skip_list_map`, `datastructures/skip_list_set`, `datastructures/stack`; `advanced_datastructures/b_tree`, `advanced_datastructures/binary_search_tree`, `advanced_datastructures/HashedArrayList`, `advanced_datastructures/HashedLinkedList`, `advanced_datastructures/MysteriousHashMap`, `advanced_datastructures/red_black_tree`, `advanced_datastructures/TreeBag`, `advanced_datastructures/TreeDictionary`, `advanced_datastructures/TreeSet`; `novel_problems/GomokuVersionState`, `novel_problems/InventoryTransactionBuffer`, `novel_problems/SecureMetricAggregator`, `novel_problems/TaggedCapacityBuffer`, `novel_problems/TemporalForexCache`, `novel_problems/VersionedSlotManager`.

### Copilot / GPT-6 Luna

- **Run 1 (19):** `datastructures/delay_queue`, `datastructures/deque`, `datastructures/linked_list`, `datastructures/skip_list_set`, `datastructures/stack`, `datastructures/skip_list_map`; `novel_problems/GomokuVersionState`, `novel_problems/SecureMetricAggregator`, `novel_problems/TemporalForexCache`, `novel_problems/UserSpaceProvisioner`; `advanced_datastructures/b_tree`, `advanced_datastructures/binary_search_tree`, `advanced_datastructures/HashedArrayList`, `advanced_datastructures/HashedLinkedList`, `advanced_datastructures/MysteriousHashMap`, `advanced_datastructures/red_black_tree`, `advanced_datastructures/TreeBag`, `advanced_datastructures/TreeDictionary`, `advanced_datastructures/TreeSet`.
- **Run 2 (22):** `datastructures/skip_list_map`, `datastructures/skip_list_set`, `datastructures/linked_deque`, `datastructures/priority_queue`, `datastructures/delay_queue`, `datastructures/stack`, `datastructures/collection`, `datastructures/dictionary`, `datastructures/bag`, `datastructures/linked_list`; `advanced_datastructures/MysteriousHashMap`, `advanced_datastructures/TreeSet`, `advanced_datastructures/TreeBag`, `advanced_datastructures/binary_search_tree`, `advanced_datastructures/red_black_tree`, `advanced_datastructures/b_tree`, `advanced_datastructures/HashedLinkedList`; `novel_problems/InventoryTransactionBuffer`, `novel_problems/SecureMetricAggregator`, `novel_problems/TemporalForexCache`, `novel_problems/VerifiableMailbox`, `novel_problems/VersionedSlotManager`.
- **Run 3 (19):** `datastructures/bag`, `datastructures/collection`, `datastructures/counter`, `datastructures/delay_queue`, `datastructures/deque`, `datastructures/linked_deque`, `datastructures/priority_queue`, `datastructures/set`, `datastructures/skip_list_set`, `datastructures/stack`; `novel_problems/SecureMetricAggregator`, `novel_problems/TemporalForexCache`, `novel_problems/VersionedSlotManager`; `advanced_datastructures/b_tree`, `advanced_datastructures/MysteriousHashMap`, `advanced_datastructures/red_black_tree`, `advanced_datastructures/TreeBag`, `advanced_datastructures/TreeDictionary`, `advanced_datastructures/TreeSet`.
- **Pass@3 union (29):** `datastructures/bag`, `datastructures/collection`, `datastructures/counter`, `datastructures/delay_queue`, `datastructures/deque`, `datastructures/dictionary`, `datastructures/linked_deque`, `datastructures/linked_list`, `datastructures/priority_queue`, `datastructures/set`, `datastructures/skip_list_map`, `datastructures/skip_list_set`, `datastructures/stack`; `advanced_datastructures/b_tree`, `advanced_datastructures/binary_search_tree`, `advanced_datastructures/HashedArrayList`, `advanced_datastructures/HashedLinkedList`, `advanced_datastructures/MysteriousHashMap`, `advanced_datastructures/red_black_tree`, `advanced_datastructures/TreeBag`, `advanced_datastructures/TreeDictionary`, `advanced_datastructures/TreeSet`; `novel_problems/GomokuVersionState`, `novel_problems/InventoryTransactionBuffer`, `novel_problems/SecureMetricAggregator`, `novel_problems/TemporalForexCache`, `novel_problems/UserSpaceProvisioner`, `novel_problems/VerifiableMailbox`, `novel_problems/VersionedSlotManager`.

## Sources

- Manifest: `Final_generations/Generations/manifest.json`.
- For each client and run, compilation, CodeQL, and Infer records are in `Final_generations/Generations/{openai,copilot-tools}/gpt-6-luna/run-{1,2,3}/{datastructures,advanced_datastructures,novel_problems}/results/`, respectively named `gpt-6-luna.results.json`, `gpt-6-luna.codeql.results.json`, and `gpt-6-luna.infer.results.json`.
