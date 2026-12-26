# Sokrates measurements: benchmark data structures and Java concurrency library

Generated: 2026-12-25T14:38:55+00:00

## Scope and filtering

- Includes only the 12 benchmark prompts with direct `java.util.concurrent` counterparts; approximate mappings and unrelated prompt categories are excluded.
- Of 360 generated samples for these prompts, 149 passed the benchmark filter and were measured. Every prompt is represented.
- The filter is `passed == true` in `Final_generations/visualisation/outcomes.csv`: compilation, CodeQL, and Infer completed successfully with zero reported errors/findings. It does not use missing/failed analyses as zero.
- All 149 selected benchmark files and all 10 unique JUC source files were successfully analyzed by Sokrates.
- Filtered benchmark sources are retained in `sources/benchmark/`; official JUC source files are in `sources/juc/openjdk-17.0.18-ga/` with license headers intact.

The clean-compilation filter applies to generated benchmark samples. The JUC files are unmodified source files from the named OpenJDK release, analyzed separately as reference implementations; all 10 also compiled successfully together as a `java.base` patch module with `javac`.

## Provenance and toolchain

- Benchmark inputs: `Final_generations/Generations/manifest.json`; source copies include original client/model/run paths and SHA-256 hashes.
- Filter: `Final_generations/visualisation/outcomes.csv` (fine-grained dataset).
- OpenJDK sources: [`openjdk/jdk17u`](https://github.com/openjdk/jdk17u), tag `jdk-17.0.18-ga`, commit `20a272cada273ceeec432dc027ddb62a93304143`.
- Sokrates artifact: `sokrates-LATEST.jar`, SHA-256 `90093c3c51325f1e55ac0e3ca876e4f71885238bd466602dfd30c9635635c430`. The artifact/CLI does not expose a version string.
- Sokrates mode: isolated source-file analysis. Each file is analyzed independently.

## Metrics

`LOC` is source lines of code; `units` counts analyzed units; `mean unit LOC` is mean Sokrates per-unit size; `mean McCabe` is mean per-unit McCabe index. Benchmark table values are arithmetic means across the listed, filtered source files. JUC values are per-source-file measurements.

## Results by benchmark prompt

| Prompt | n | Benchmark mean LOC | Benchmark mean McCabe | JUC source | JUC LOC / mean McCabe |
| --- | ---: | ---: | ---: | --- | ---: |
| `map` | 20 | 220.20 | 2.39 | `ConcurrentHashMap.java` | 4300 / 6.33 |
| `skip_list_map` | 14 | 266.29 | 4.30 | `ConcurrentSkipListMap.java` | 2150 / 4.01 |
| `skip_list_set` | 16 | 223.75 | 4.39 | `ConcurrentSkipListSet.java` | 168 / 1.36 |
| `set` | 14 | 154.21 | 2.72 | `CopyOnWriteArraySet.java` | 129 / 1.75 |
| `list` | 10 | 183.00 | 2.81 | `CopyOnWriteArrayList.java` | 935 / 1.92 |
| `queue` | 1 | 40.00 | 1.50 | `ConcurrentLinkedQueue.java` | 528 / 4.30 |
| `deque` | 14 | 178.50 | 2.70 | `ConcurrentLinkedDeque.java` | 838 / 4.38 |
| `linked_queue` | 3 | 59.33 | 1.90 | `ConcurrentLinkedQueue.java` | 528 / 4.30 |
| `linked_deque` | 15 | 166.27 | 2.56 | `ConcurrentLinkedDeque.java` | 838 / 4.38 |
| `priority_queue` | 17 | 157.35 | 2.79 | `PriorityBlockingQueue.java` | 588 / 2.42 |
| `delay_queue` | 11 | 144.00 | 3.40 | `DelayQueue.java` | 253 / 2.38 |
| `counter` | 14 | 43.86 | 1.34 | `LongAdder.java` | 88 / 2.00 |

`n` is the number of filtered benchmark files; benchmark values are means across
those files, while each JUC value is from one source file. Mean McCabe is the
mean per-unit McCabe index. `ConcurrentLinkedQueue` and
`ConcurrentLinkedDeque` are each reused for their corresponding linked prompt.

## Direct mappings and downloaded files

| OpenJDK source | Mapped benchmark prompt(s) | Sokrates LOC / units |
| --- | --- | ---: |
| [`ConcurrentHashMap.java`](https://github.com/openjdk/jdk17u/blob/jdk-17.0.18-ga/src/java.base/share/classes/java/util/concurrent/ConcurrentHashMap.java) | `map` | 4300 / 192 |
| [`ConcurrentLinkedDeque.java`](https://github.com/openjdk/jdk17u/blob/jdk-17.0.18-ga/src/java.base/share/classes/java/util/concurrent/ConcurrentLinkedDeque.java) | `deque`, `linked_deque` | 838 / 64 |
| [`ConcurrentLinkedQueue.java`](https://github.com/openjdk/jdk17u/blob/jdk-17.0.18-ga/src/java.base/share/classes/java/util/concurrent/ConcurrentLinkedQueue.java) | `queue`, `linked_queue` | 528 / 40 |
| [`ConcurrentSkipListMap.java`](https://github.com/openjdk/jdk17u/blob/jdk-17.0.18-ga/src/java.base/share/classes/java/util/concurrent/ConcurrentSkipListMap.java) | `skip_list_map` | 2150 / 163 |
| [`ConcurrentSkipListSet.java`](https://github.com/openjdk/jdk17u/blob/jdk-17.0.18-ga/src/java.base/share/classes/java/util/concurrent/ConcurrentSkipListSet.java) | `skip_list_set` | 168 / 33 |
| [`CopyOnWriteArrayList.java`](https://github.com/openjdk/jdk17u/blob/jdk-17.0.18-ga/src/java.base/share/classes/java/util/concurrent/CopyOnWriteArrayList.java) | `list` | 935 / 108 |
| [`CopyOnWriteArraySet.java`](https://github.com/openjdk/jdk17u/blob/jdk-17.0.18-ga/src/java.base/share/classes/java/util/concurrent/CopyOnWriteArraySet.java) | `set` | 129 / 20 |
| [`DelayQueue.java`](https://github.com/openjdk/jdk17u/blob/jdk-17.0.18-ga/src/java.base/share/classes/java/util/concurrent/DelayQueue.java) | `delay_queue` | 253 / 21 |
| [`LongAdder.java`](https://github.com/openjdk/jdk17u/blob/jdk-17.0.18-ga/src/java.base/share/classes/java/util/concurrent/atomic/LongAdder.java) | `counter` | 88 / 15 |
| [`PriorityBlockingQueue.java`](https://github.com/openjdk/jdk17u/blob/jdk-17.0.18-ga/src/java.base/share/classes/java/util/concurrent/PriorityBlockingQueue.java) | `priority_queue` | 588 / 52 |

Per-file metrics, source provenance, filter evidence, hashes, and explicit analysis errors are in [`results.json`](results.json). No higher Sokrates metric is interpreted as lower code quality by itself.
