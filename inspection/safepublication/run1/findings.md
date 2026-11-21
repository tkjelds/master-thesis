# Run-1 safe-publication findings

**Summary:** 4 false positives, 0 true positives, and 116 inconclusive findings out of 120. The selected report counts reconcile with all expected totals; there are no count mismatches.

| Category | Problem | Expected | Selected |
|---|---|---:|---:|
| Data structures | `skip_list_map` | 14 | 14 |
| Data structures | `skip_list_set` | 12 | 12 |
| Advanced data structures | `HashedArrayList` | 21 | 21 |
| Advanced data structures | `HashedLinkedList` | 9 | 9 |
| Novel problems | `HarmonicBufferedStream` | 32 | 32 |
| Novel problems | `RPGCharacter` | 32 | 32 |

**Missing context:** For inconclusive findings, the supplied Java file does not establish the external publication path needed to decide whether constructor/initializer writes are safely visible; the inspector therefore did not infer a verdict. In all findings, the issue message is the CodeQL report that the thread-safe-annotated class has a field that is not safely published.

## Individual findings

### 1. Data structures / `skip_list_map` — Haiku Harness (`copilot-tools/claude-haiku-5.5`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/claude-haiku-5.5/run-1/datastructures/SkipListMap.java`
- **CodeQL:** line 26; The class [SkipListMap](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  26: private long seed = System.nanoTime() | 1L;
  231: seed = x;
  ```
- **Reasoning:** The inspector found that `seed` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 2. Data structures / `skip_list_map` — Haiku Harness (`copilot-tools/claude-haiku-5.5`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/claude-haiku-5.5/run-1/datastructures/SkipListMap.java`
- **CodeQL:** line 24; The class [SkipListMap](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  24: private int level = 1;
  169: level = 1;
  ```
- **Reasoning:** The inspector found that `level` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 3. Data structures / `skip_list_map` — Haiku API (`anthropic/claude-haiku-5-5`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/anthropic/claude-haiku-5-5/run-1/datastructures/ConcurrentSkipListMap.java`
- **CodeQL:** line 61; The class [ConcurrentSkipListMap](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  61: private long seed;
  75: this.seed = 0x9E3779B97F4A7C15L;
  ```
- **Reasoning:** The inspector found that `seed` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 4. Data structures / `skip_list_map` — Haiku API (`anthropic/claude-haiku-5-5`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/anthropic/claude-haiku-5-5/run-1/datastructures/ConcurrentSkipListMap.java`
- **CodeQL:** line 59; The class [ConcurrentSkipListMap](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  59: private int level;
  73: this.level = 1;
  ```
- **Reasoning:** The inspector found that `level` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 5. Data structures / `skip_list_map` — Sonnet Harness (`copilot-tools/claude-sonnet-5.5`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/claude-sonnet-5.5/run-1/datastructures/ConcurrentSkipListMapImpl.java`
- **CodeQL:** line 26; The class [ConcurrentSkipListMapImpl](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  26: private int seed = 123456789;
  ```
- **Reasoning:** The inspector found that `seed` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 6. Data structures / `skip_list_map` — Sonnet API (`anthropic/claude-sonnet-5-5`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/anthropic/claude-sonnet-5-5/run-1/datastructures/ConcurrentSkipListMap.java`
- **CodeQL:** line 48; The class [ConcurrentSkipListMap](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  48: private long seed;
  57: seed = 0x9E3779B97F4A7C15L ^ System.nanoTime();
  ```
- **Reasoning:** The inspector found that `seed` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 7. Data structures / `skip_list_map` — Sonnet API (`anthropic/claude-sonnet-5-5`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/anthropic/claude-sonnet-5-5/run-1/datastructures/ConcurrentSkipListMap.java`
- **CodeQL:** line 46; The class [ConcurrentSkipListMap](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  46: private int levelCount = 1;
  217: levelCount = lvl;
  ```
- **Reasoning:** The inspector found that `levelCount` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 8. Data structures / `skip_list_map` — Luna Harness (`copilot-tools/gpt-6-luna`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/gpt-6-luna/run-1/datastructures/SkipListMap.java`
- **CodeQL:** line 11; The class [SkipListMap](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  11: private long randomState = 0x9E3779B97F4A7C15L;
  ```
- **Reasoning:** The inspector found that `randomState` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 9. Data structures / `skip_list_map` — Luna Harness (`copilot-tools/gpt-6-luna`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/gpt-6-luna/run-1/datastructures/SkipListMap.java`
- **CodeQL:** line 9; The class [SkipListMap](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  9: private int level = 1;
  57: level = newLevel;
  ```
- **Reasoning:** The inspector found that `level` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 10. Data structures / `skip_list_map` — Luna API (`openai/gpt-6-luna`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/openai/gpt-6-luna/run-1/datastructures/SkipListMap.java`
- **CodeQL:** line 25; The class [SkipListMap](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  25: private long randomState = 0x9E3779B97F4A7C15L;
  174: randomState = x;
  ```
- **Reasoning:** The inspector found that `randomState` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 11. Data structures / `skip_list_map` — Terra Harness (`copilot-tools/gpt-6.1-terra`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/gpt-6.1-terra/run-1/datastructures/SkipListMap.java`
- **CodeQL:** line 32; The class [SkipListMap](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  32: private long randomState = 0x9E3779B97F4A7C15L;
  ```
- **Reasoning:** The inspector found that `randomState` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 12. Data structures / `skip_list_map` — Terra Harness (`copilot-tools/gpt-6.1-terra`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/gpt-6.1-terra/run-1/datastructures/SkipListMap.java`
- **CodeQL:** line 30; The class [SkipListMap](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  30: private int levels = 1;
  128: levels = height;
  ```
- **Reasoning:** The inspector found that `levels` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 13. Data structures / `skip_list_map` — Terra API (`openai/gpt-6.1-terra`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/openai/gpt-6.1-terra/run-1/datastructures/SkipListMap.java`
- **CodeQL:** line 36; The class [SkipListMap](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  36: private int randomState = 0x6d2b79f5;
  55: randomState = x;
  ```
- **Reasoning:** The inspector found that `randomState` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 14. Data structures / `skip_list_map` — Terra API (`openai/gpt-6.1-terra`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/openai/gpt-6.1-terra/run-1/datastructures/SkipListMap.java`
- **CodeQL:** line 34; The class [SkipListMap](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  34: private int level = 1;
  119: level = newLevel;
  ```
- **Reasoning:** The inspector found that `level` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 15. Data structures / `skip_list_set` — Haiku Harness (`copilot-tools/claude-haiku-5.5`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/claude-haiku-5.5/run-1/datastructures/ConcurrentSkipListSet.java`
- **CodeQL:** line 13; The class [ConcurrentSkipListSet](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  13: private long seed = SEED_INIT;
  ```
- **Reasoning:** The inspector found that `seed` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 16. Data structures / `skip_list_set` — Haiku Harness (`copilot-tools/claude-haiku-5.5`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/claude-haiku-5.5/run-1/datastructures/ConcurrentSkipListSet.java`
- **CodeQL:** line 11; The class [ConcurrentSkipListSet](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  11: private int level;
  40: this.level = 1;
  ```
- **Reasoning:** The inspector found that `level` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 17. Data structures / `skip_list_set` — Haiku API (`anthropic/claude-haiku-5-5`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/anthropic/claude-haiku-5-5/run-1/datastructures/ConcurrentSkipListSet.java`
- **CodeQL:** line 44; The class [ConcurrentSkipListSet](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  44: private long rng;
  64: this.rng = 0x9E3779B97F4A7C15L;
  ```
- **Reasoning:** The inspector found that `rng` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 18. Data structures / `skip_list_set` — Haiku API (`anthropic/claude-haiku-5-5`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/anthropic/claude-haiku-5-5/run-1/datastructures/ConcurrentSkipListSet.java`
- **CodeQL:** line 43; The class [ConcurrentSkipListSet](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  43: private int level;
  62: this.level = 1;
  ```
- **Reasoning:** The inspector found that `level` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 19. Data structures / `skip_list_set` — Sonnet API (`anthropic/claude-sonnet-5-5`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/anthropic/claude-sonnet-5-5/run-1/datastructures/SkipListSet.java`
- **CodeQL:** line 35; The class [SkipListSet](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  35: private long seed = 0x9E3779B97F4A7C15L ^ System.nanoTime();
  65: seed = x;
  ```
- **Reasoning:** The inspector found that `seed` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 20. Data structures / `skip_list_set` — Luna Harness (`copilot-tools/gpt-6-luna`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/gpt-6-luna/run-1/datastructures/SkipListSet.java`
- **CodeQL:** line 22; The class [SkipListSet](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  22: private int randomState = 0x6D2B79F5;
  162: randomState = value;
  ```
- **Reasoning:** The inspector found that `randomState` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 21. Data structures / `skip_list_set` — Luna Harness (`copilot-tools/gpt-6-luna`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/gpt-6-luna/run-1/datastructures/SkipListSet.java`
- **CodeQL:** line 20; The class [SkipListSet](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  20: private int currentLevel = 1;
  51: currentLevel = level;
  ```
- **Reasoning:** The inspector found that `currentLevel` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 22. Data structures / `skip_list_set` — Luna API (`openai/gpt-6-luna`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/openai/gpt-6-luna/run-1/datastructures/SkipListSet.java`
- **CodeQL:** line 21; The class [SkipListSet](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  21: private long randomState = 0x9E3779B97F4A7C15L;
  ```
- **Reasoning:** The inspector found that `randomState` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 23. Data structures / `skip_list_set` — Terra Harness (`copilot-tools/gpt-6.1-terra`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/gpt-6.1-terra/run-1/datastructures/SkipListSet.java`
- **CodeQL:** line 26; The class [SkipListSet](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  26: private int randomState = 0x6d2b79f5;
  33: randomState = x;
  ```
- **Reasoning:** The inspector found that `randomState` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 24. Data structures / `skip_list_set` — Terra Harness (`copilot-tools/gpt-6.1-terra`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/gpt-6.1-terra/run-1/datastructures/SkipListSet.java`
- **CodeQL:** line 24; The class [SkipListSet](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  24: private int level = 1;
  72: level = height;
  ```
- **Reasoning:** The inspector found that `level` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 25. Data structures / `skip_list_set` — Terra API (`openai/gpt-6.1-terra`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/openai/gpt-6.1-terra/run-1/datastructures/ConcurrentSkipListSet.java`
- **CodeQL:** line 27; The class [ConcurrentSkipListSet](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  27: private int randomState = 0x6d2b79f5;
  36: randomState = x;
  ```
- **Reasoning:** The inspector found that `randomState` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 26. Data structures / `skip_list_set` — Terra API (`openai/gpt-6.1-terra`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/openai/gpt-6.1-terra/run-1/datastructures/ConcurrentSkipListSet.java`
- **CodeQL:** line 25; The class [ConcurrentSkipListSet](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  25: private int levels = 1;
  82: levels = height;
  ```
- **Reasoning:** The inspector found that `levels` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 27. Advanced data structures / `HashedArrayList` — Haiku Harness (`copilot-tools/claude-haiku-5.5`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/claude-haiku-5.5/run-1/advanced_datastructures/HashedArrayList.java`
- **CodeQL:** line 12; The class [HashedArrayList](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  12: private int[] buckets;
  19: buckets = new int[bucketCountFor(DEFAULT_CAPACITY)];
  ```
- **Reasoning:** The inspector found that `buckets` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 28. Advanced data structures / `HashedArrayList` — Haiku Harness (`copilot-tools/claude-haiku-5.5`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/claude-haiku-5.5/run-1/advanced_datastructures/HashedArrayList.java`
- **CodeQL:** line 11; The class [HashedArrayList](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  11: private int[] next;
  18: next = new int[DEFAULT_CAPACITY];
  ```
- **Reasoning:** The inspector found that `next` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 29. Advanced data structures / `HashedArrayList` — Haiku Harness (`copilot-tools/claude-haiku-5.5`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/claude-haiku-5.5/run-1/advanced_datastructures/HashedArrayList.java`
- **CodeQL:** line 10; The class [HashedArrayList](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  10: private int[] hashes;
  17: hashes = new int[DEFAULT_CAPACITY];
  ```
- **Reasoning:** The inspector found that `hashes` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 30. Advanced data structures / `HashedArrayList` — Haiku Harness (`copilot-tools/claude-haiku-5.5`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/claude-haiku-5.5/run-1/advanced_datastructures/HashedArrayList.java`
- **CodeQL:** line 9; The class [HashedArrayList](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  9: private Object[] items;
  16: items = new Object[DEFAULT_CAPACITY];
  ```
- **Reasoning:** The inspector found that `items` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 31. Advanced data structures / `HashedArrayList` — Haiku API (`anthropic/claude-haiku-5-5`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/anthropic/claude-haiku-5-5/run-1/advanced_datastructures/HashedArrayList.java`
- **CodeQL:** line 19; The class [HashedArrayList](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  19: private int[] buckets;
  30: buckets = new int[INITIAL_BUCKETS];
  ```
- **Reasoning:** The inspector found that `buckets` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 32. Advanced data structures / `HashedArrayList` — Haiku API (`anthropic/claude-haiku-5-5`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/anthropic/claude-haiku-5-5/run-1/advanced_datastructures/HashedArrayList.java`
- **CodeQL:** line 17; The class [HashedArrayList](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  17: private int[] next;
  29: next = new int[INITIAL_CAPACITY];
  ```
- **Reasoning:** The inspector found that `next` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 33. Advanced data structures / `HashedArrayList` — Haiku API (`anthropic/claude-haiku-5-5`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/anthropic/claude-haiku-5-5/run-1/advanced_datastructures/HashedArrayList.java`
- **CodeQL:** line 15; The class [HashedArrayList](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  15: private int[] hashes;
  28: hashes = new int[INITIAL_CAPACITY];
  ```
- **Reasoning:** The inspector found that `hashes` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 34. Advanced data structures / `HashedArrayList` — Haiku API (`anthropic/claude-haiku-5-5`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/anthropic/claude-haiku-5-5/run-1/advanced_datastructures/HashedArrayList.java`
- **CodeQL:** line 13; The class [HashedArrayList](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  13: private Object[] elements;
  27: elements = new Object[INITIAL_CAPACITY];
  ```
- **Reasoning:** The inspector found that `elements` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 35. Advanced data structures / `HashedArrayList` — Sonnet Harness (`copilot-tools/claude-sonnet-5.5`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/claude-sonnet-5.5/run-1/advanced_datastructures/HashedArrayList.java`
- **CodeQL:** line 11; The class [HashedArrayList](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  11: private int[] vals = new int[16];
  57: vals = nv;
  ```
- **Reasoning:** The inspector found that `vals` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 36. Advanced data structures / `HashedArrayList` — Sonnet Harness (`copilot-tools/claude-sonnet-5.5`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/claude-sonnet-5.5/run-1/advanced_datastructures/HashedArrayList.java`
- **CodeQL:** line 10; The class [HashedArrayList](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  10: private Object[] keys = new Object[16];
  56: keys = nk;
  ```
- **Reasoning:** The inspector found that `keys` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 37. Advanced data structures / `HashedArrayList` — Sonnet Harness (`copilot-tools/claude-sonnet-5.5`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/claude-sonnet-5.5/run-1/advanced_datastructures/HashedArrayList.java`
- **CodeQL:** line 6; The class [HashedArrayList](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  6: private Object[] items = new Object[8];
  90: items = n;
  ```
- **Reasoning:** The inspector found that `items` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 38. Advanced data structures / `HashedArrayList` — Sonnet API (`anthropic/claude-sonnet-5-5`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/anthropic/claude-sonnet-5-5/run-1/advanced_datastructures/HashedArrayList.java`
- **CodeQL:** line 22; The class [HashedArrayList](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  22: private Entry<T>[] buckets;
  28: buckets = (Entry<T>[]) new Entry[16];
  ```
- **Reasoning:** The inspector found that `buckets` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 39. Advanced data structures / `HashedArrayList` — Sonnet API (`anthropic/claude-sonnet-5-5`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/anthropic/claude-sonnet-5-5/run-1/advanced_datastructures/HashedArrayList.java`
- **CodeQL:** line 21; The class [HashedArrayList](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  21: private Entry<T>[] seq;
  27: seq = (Entry<T>[]) new Entry[16];
  ```
- **Reasoning:** The inspector found that `seq` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 40. Advanced data structures / `HashedArrayList` — Luna Harness (`copilot-tools/gpt-6-luna`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/gpt-6-luna/run-1/advanced_datastructures/HashedArrayList.java`
- **CodeQL:** line 22; The class [HashedArrayList](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  22: private Entry[] buckets = new Entry[INITIAL_TABLE_CAPACITY];
  257: buckets = expanded;
  ```
- **Reasoning:** The inspector found that `buckets` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 41. Advanced data structures / `HashedArrayList` — Luna Harness (`copilot-tools/gpt-6-luna`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/gpt-6-luna/run-1/advanced_datastructures/HashedArrayList.java`
- **CodeQL:** line 21; The class [HashedArrayList](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  21: private Entry[] elements = new Entry[INITIAL_ARRAY_CAPACITY];
  234: elements = expanded;
  ```
- **Reasoning:** The inspector found that `elements` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 42. Advanced data structures / `HashedArrayList` — Luna API (`openai/gpt-6-luna`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/openai/gpt-6-luna/run-1/advanced_datastructures/HashedArrayList.java`
- **CodeQL:** line 9; The class [HashedArrayList](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  9: private Entry[] buckets = new Entry[INITIAL_CAPACITY];
  252: buckets = expanded;
  ```
- **Reasoning:** The inspector found that `buckets` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 43. Advanced data structures / `HashedArrayList` — Luna API (`openai/gpt-6-luna`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/openai/gpt-6-luna/run-1/advanced_datastructures/HashedArrayList.java`
- **CodeQL:** line 8; The class [HashedArrayList](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  8: private Object[] elements = new Object[INITIAL_CAPACITY];
  230: elements = expanded;
  ```
- **Reasoning:** The inspector found that `elements` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 44. Advanced data structures / `HashedArrayList` — Terra Harness (`copilot-tools/gpt-6.1-terra`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/gpt-6.1-terra/run-1/advanced_datastructures/HashedArrayList.java`
- **CodeQL:** line 20; The class [HashedArrayList](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  20: private Entry[] buckets = new Entry[16];
  187: buckets = newBuckets;
  ```
- **Reasoning:** The inspector found that `buckets` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 45. Advanced data structures / `HashedArrayList` — Terra Harness (`copilot-tools/gpt-6.1-terra`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/gpt-6.1-terra/run-1/advanced_datastructures/HashedArrayList.java`
- **CodeQL:** line 19; The class [HashedArrayList](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  19: private Entry[] entries = new Entry[8];
  186: entries = newEntries;
  ```
- **Reasoning:** The inspector found that `entries` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 46. Advanced data structures / `HashedArrayList` — Terra API (`openai/gpt-6.1-terra`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/openai/gpt-6.1-terra/run-1/advanced_datastructures/HashedArrayList.java`
- **CodeQL:** line 23; The class [HashedArrayList](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  23: private Entry[] table = new Entry[INITIAL_CAPACITY];
  238: table = replacement;
  ```
- **Reasoning:** The inspector found that `table` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 47. Advanced data structures / `HashedArrayList` — Terra API (`openai/gpt-6.1-terra`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/openai/gpt-6.1-terra/run-1/advanced_datastructures/HashedArrayList.java`
- **CodeQL:** line 22; The class [HashedArrayList](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  22: private Entry[] elements = new Entry[INITIAL_CAPACITY];
  217: elements = replacement;
  ```
- **Reasoning:** The inspector found that `elements` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 48. Advanced data structures / `HashedLinkedList` — Haiku API (`anthropic/claude-haiku-5-5`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/anthropic/claude-haiku-5-5/run-1/advanced_datastructures/HashedLinkedList.java`
- **CodeQL:** line 21; The class [HashedLinkedList](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  21: private Node[] table;
  25: table = newTable(INITIAL_CAPACITY);
  ```
- **Reasoning:** The inspector found that `table` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 49. Advanced data structures / `HashedLinkedList` — Sonnet Harness (`copilot-tools/claude-sonnet-5.5`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/claude-sonnet-5.5/run-1/advanced_datastructures/HashedLinkedList.java`
- **CodeQL:** line 19; The class [HashedLinkedList](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  19: private Node[] table;
  23: table = new Node[16];
  ```
- **Reasoning:** The inspector found that `table` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 50. Advanced data structures / `HashedLinkedList` — Sonnet API (`anthropic/claude-sonnet-5-5`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/anthropic/claude-sonnet-5-5/run-1/advanced_datastructures/HashedLinkedList.java`
- **CodeQL:** line 29; The class [HashedLinkedList](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  29: private int threshold;
  34: threshold = (int) (table.length * 0.75);
  ```
- **Reasoning:** The inspector found that `threshold` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 51. Advanced data structures / `HashedLinkedList` — Sonnet API (`anthropic/claude-sonnet-5-5`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/anthropic/claude-sonnet-5-5/run-1/advanced_datastructures/HashedLinkedList.java`
- **CodeQL:** line 28; The class [HashedLinkedList](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  28: private Node<T>[] table;
  33: table = (Node<T>[]) new Node[16];
  ```
- **Reasoning:** The inspector found that `table` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 52. Advanced data structures / `HashedLinkedList` — Luna Harness (`copilot-tools/gpt-6-luna`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/gpt-6-luna/run-1/advanced_datastructures/HashedLinkedList.java`
- **CodeQL:** line 6; The class [HashedLinkedList](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  6: private Object[] buckets = new Object[16];
  231: buckets = expanded;
  ```
- **Reasoning:** The inspector found that `buckets` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 53. Advanced data structures / `HashedLinkedList` — Luna API (`openai/gpt-6-luna`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/openai/gpt-6-luna/run-1/advanced_datastructures/HashedLinkedList.java`
- **CodeQL:** line 22; The class [HashedLinkedList](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  22: private Node[] buckets = new Node[INITIAL_CAPACITY];
  272: buckets = newBuckets;
  ```
- **Reasoning:** The inspector found that `buckets` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 54. Advanced data structures / `HashedLinkedList` — Terra Harness (`copilot-tools/gpt-6.1-terra`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/gpt-6.1-terra/run-1/advanced_datastructures/HashedLinkedList.java`
- **CodeQL:** line 22; The class [HashedLinkedList](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  22: private Node<T>[] buckets = newTable(INITIAL_CAPACITY);
  99: buckets = newBuckets;
  ```
- **Reasoning:** The inspector found that `buckets` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 55. Advanced data structures / `HashedLinkedList` — Terra API (`openai/gpt-6.1-terra`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/openai/gpt-6.1-terra/run-1/advanced_datastructures/HashedLinkedList.java`
- **CodeQL:** line 23; The class [HashedLinkedList](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  23: private int threshold = INITIAL_CAPACITY - INITIAL_CAPACITY / 4;
  65: threshold = Integer.MAX_VALUE;
  ```
- **Reasoning:** The inspector found that `threshold` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 56. Advanced data structures / `HashedLinkedList` — Terra API (`openai/gpt-6.1-terra`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/openai/gpt-6.1-terra/run-1/advanced_datastructures/HashedLinkedList.java`
- **CodeQL:** line 22; The class [HashedLinkedList](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  22: private Node<T>[] buckets = newTable(INITIAL_CAPACITY);
  81: buckets = newBuckets;
  ```
- **Reasoning:** The inspector found that `buckets` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 57. Novel problems / `HarmonicBufferedStream` — Haiku Harness (`copilot-tools/claude-haiku-5.5`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/claude-haiku-5.5/run-1/novel_problems/HarmonicBufferedStream.java`
- **CodeQL:** line 100; The class [HarmonicBufferedStream](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  100: private byte[] buffer = new byte[INITIAL_CAPACITY];
  227: buffer = grown;
  ```
- **Reasoning:** The inspector found that `buffer` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 58. Novel problems / `HarmonicBufferedStream` — Haiku Harness (`copilot-tools/claude-haiku-5.5`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/claude-haiku-5.5/run-1/novel_problems/HarmonicBufferedStream.java`
- **CodeQL:** line 99; The class [HarmonicBufferedStream](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  99: private State state = State.OPEN;
  126: state = State.READING;
  ```
- **Reasoning:** The inspector found that `state` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 59. Novel problems / `HarmonicBufferedStream` — Haiku Harness (`copilot-tools/claude-haiku-5.5`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/claude-haiku-5.5/run-1/novel_problems/HarmonicBufferedStream.java`
- **CodeQL:** line 98; The class [HarmonicBufferedStream](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  98: private CompletionListener listener;
  111: this.listener = listener;
  ```
- **Reasoning:** The inspector found that `listener` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 60. Novel problems / `HarmonicBufferedStream` — Haiku Harness (`copilot-tools/claude-haiku-5.5`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/claude-haiku-5.5/run-1/novel_problems/HarmonicBufferedStream.java`
- **CodeQL:** line 97; The class [HarmonicBufferedStream](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  97: private ChunkSource source;
  110: this.source = source;
  ```
- **Reasoning:** The inspector found that `source` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 61. Novel problems / `HarmonicBufferedStream` — Haiku API (`anthropic/claude-haiku-5-5`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/anthropic/claude-haiku-5-5/run-1/novel_problems/HarmonicBufferedStream.java`
- **CodeQL:** line 93; The class [HarmonicBufferedStream](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  93: private byte[] buffer = new byte[64];// guarded by lock
  270: buffer = grown;
  ```
- **Reasoning:** The inspector found that `buffer` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 62. Novel problems / `HarmonicBufferedStream` — Haiku API (`anthropic/claude-haiku-5-5`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/anthropic/claude-haiku-5-5/run-1/novel_problems/HarmonicBufferedStream.java`
- **CodeQL:** line 90; The class [HarmonicBufferedStream](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  90: private State state = State.OPEN;    // guarded by lock
  117: state = State.READING;
  ```
- **Reasoning:** The inspector found that `state` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 63. Novel problems / `HarmonicBufferedStream` — Haiku API (`anthropic/claude-haiku-5-5`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/anthropic/claude-haiku-5-5/run-1/novel_problems/HarmonicBufferedStream.java`
- **CodeQL:** line 89; The class [HarmonicBufferedStream](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  89: private CompletionListener listener; // guarded by lock
  105: this.listener = listener;
  ```
- **Reasoning:** The inspector found that `listener` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 64. Novel problems / `HarmonicBufferedStream` — Haiku API (`anthropic/claude-haiku-5-5`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/anthropic/claude-haiku-5-5/run-1/novel_problems/HarmonicBufferedStream.java`
- **CodeQL:** line 88; The class [HarmonicBufferedStream](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  88: private ChunkSource source;          // guarded by lock
  104: this.source = source;
  ```
- **Reasoning:** The inspector found that `source` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 65. Novel problems / `HarmonicBufferedStream` — Sonnet Harness (`copilot-tools/claude-sonnet-5.5`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/claude-sonnet-5.5/run-1/novel_problems/HarmonicBufferedStream.java`
- **CodeQL:** line 90; The class [HarmonicBufferedStream](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  90: private byte[] buffer = new byte[64];
  193: buffer = nb;
  ```
- **Reasoning:** The inspector found that `buffer` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 66. Novel problems / `HarmonicBufferedStream` — Sonnet Harness (`copilot-tools/claude-sonnet-5.5`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/claude-sonnet-5.5/run-1/novel_problems/HarmonicBufferedStream.java`
- **CodeQL:** line 88; The class [HarmonicBufferedStream](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  88: private State state = State.OPEN;
  111: state = State.READING;
  ```
- **Reasoning:** The inspector found that `state` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 67. Novel problems / `HarmonicBufferedStream` — Sonnet Harness (`copilot-tools/claude-sonnet-5.5`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/claude-sonnet-5.5/run-1/novel_problems/HarmonicBufferedStream.java`
- **CodeQL:** line 87; The class [HarmonicBufferedStream](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  87: private CompletionListener listener;
  99: this.listener = listener;
  ```
- **Reasoning:** The inspector found that `listener` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 68. Novel problems / `HarmonicBufferedStream` — Sonnet Harness (`copilot-tools/claude-sonnet-5.5`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/claude-sonnet-5.5/run-1/novel_problems/HarmonicBufferedStream.java`
- **CodeQL:** line 86; The class [HarmonicBufferedStream](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  86: private ChunkSource source;
  98: this.source = source;
  ```
- **Reasoning:** The inspector found that `source` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 69. Novel problems / `HarmonicBufferedStream` — Sonnet API (`anthropic/claude-sonnet-5-5`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/anthropic/claude-sonnet-5-5/run-1/novel_problems/HarmonicBufferedStream.java`
- **CodeQL:** line 73; The class [HarmonicBufferedStream](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  73: private byte[] data = new byte[64];
  183: data = nd;
  ```
- **Reasoning:** The inspector found that `data` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 70. Novel problems / `HarmonicBufferedStream` — Sonnet API (`anthropic/claude-sonnet-5-5`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/anthropic/claude-sonnet-5-5/run-1/novel_problems/HarmonicBufferedStream.java`
- **CodeQL:** line 71; The class [HarmonicBufferedStream](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  71: private State state = State.OPEN;
  103: state = State.READING;
  ```
- **Reasoning:** The inspector found that `state` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 71. Novel problems / `HarmonicBufferedStream` — Sonnet API (`anthropic/claude-sonnet-5-5`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/anthropic/claude-sonnet-5-5/run-1/novel_problems/HarmonicBufferedStream.java`
- **CodeQL:** line 70; The class [HarmonicBufferedStream](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  70: private CompletionListener listener;
  82: this.listener = listener;
  ```
- **Reasoning:** The inspector found that `listener` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 72. Novel problems / `HarmonicBufferedStream` — Sonnet API (`anthropic/claude-sonnet-5-5`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/anthropic/claude-sonnet-5-5/run-1/novel_problems/HarmonicBufferedStream.java`
- **CodeQL:** line 69; The class [HarmonicBufferedStream](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  69: private ChunkSource source;
  81: this.source = source;
  ```
- **Reasoning:** The inspector found that `source` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 73. Novel problems / `HarmonicBufferedStream` — Luna Harness (`copilot-tools/gpt-6-luna`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/gpt-6-luna/run-1/novel_problems/HarmonicBufferedStream.java`
- **CodeQL:** line 108; The class [HarmonicBufferedStream](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  108: private State state = State.OPEN;
  131: state = State.READING;
  ```
- **Reasoning:** The inspector found that `state` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 74. Novel problems / `HarmonicBufferedStream` — Luna Harness (`copilot-tools/gpt-6-luna`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/gpt-6-luna/run-1/novel_problems/HarmonicBufferedStream.java`
- **CodeQL:** line 104; The class [HarmonicBufferedStream](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  104: private byte[] buffer = new byte[0];
  183: synchronized (lock) {
  184:     return new Snapshot(copy(buffer, bufferLength), byteCount, phase, state);
  229: private void appendLocked(byte[] chunk) {
  247: buffer = expanded;
  ```
- **Reasoning:** `buffer` is neither `final`, `static`, nor `volatile`; its initializer assigns a non-null array rather than the reference type’s default value (`null`), so it fails the query’s safe-publication conditions. Later reads and writes occur under `lock`, but that does not establish how the constructed instance itself is published. Whether the initialization is safely visible depends on that missing usage context, so the finding is inconclusive.

### 75. Novel problems / `HarmonicBufferedStream` — Luna Harness (`copilot-tools/gpt-6-luna`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/gpt-6-luna/run-1/novel_problems/HarmonicBufferedStream.java`
- **CodeQL:** line 103; The class [HarmonicBufferedStream](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  103: private CompletionListener listener;
  119: this.listener = listener;
  ```
- **Reasoning:** The inspector found that `listener` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 76. Novel problems / `HarmonicBufferedStream` — Luna Harness (`copilot-tools/gpt-6-luna`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/gpt-6-luna/run-1/novel_problems/HarmonicBufferedStream.java`
- **CodeQL:** line 102; The class [HarmonicBufferedStream](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  102: private ChunkSource source;
  118: this.source = source;
  ```
- **Reasoning:** The inspector found that `source` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 77. Novel problems / `HarmonicBufferedStream` — Luna API (`openai/gpt-6-luna`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/openai/gpt-6-luna/run-1/novel_problems/HarmonicBufferedStream.java`
- **CodeQL:** line 90; The class [HarmonicBufferedStream](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  90: private byte[] buffer = new byte[0];
  223: buffer = expanded;
  ```
- **Reasoning:** The inspector found that `buffer` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 78. Novel problems / `HarmonicBufferedStream` — Luna API (`openai/gpt-6-luna`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/openai/gpt-6-luna/run-1/novel_problems/HarmonicBufferedStream.java`
- **CodeQL:** line 88; The class [HarmonicBufferedStream](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  88: private State state = State.OPEN;
  115: state = State.READING;
  ```
- **Reasoning:** The inspector found that `state` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 79. Novel problems / `HarmonicBufferedStream` — Luna API (`openai/gpt-6-luna`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/openai/gpt-6-luna/run-1/novel_problems/HarmonicBufferedStream.java`
- **CodeQL:** line 86; The class [HarmonicBufferedStream](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  86: private CompletionListener listener;
  104: this.listener = listener;
  ```
- **Reasoning:** The inspector found that `listener` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 80. Novel problems / `HarmonicBufferedStream` — Luna API (`openai/gpt-6-luna`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/openai/gpt-6-luna/run-1/novel_problems/HarmonicBufferedStream.java`
- **CodeQL:** line 85; The class [HarmonicBufferedStream](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  85: private ChunkSource source;
  103: this.source = source;
  ```
- **Reasoning:** The inspector found that `source` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 81. Novel problems / `HarmonicBufferedStream` — Terra Harness (`copilot-tools/gpt-6.1-terra`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/gpt-6.1-terra/run-1/novel_problems/HarmonicBufferedStream.java`
- **CodeQL:** line 83; The class [HarmonicBufferedStream](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  83: private byte[] buffer = new byte[0];
  184: buffer = expanded;
  ```
- **Reasoning:** The inspector found that `buffer` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 82. Novel problems / `HarmonicBufferedStream` — Terra Harness (`copilot-tools/gpt-6.1-terra`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/gpt-6.1-terra/run-1/novel_problems/HarmonicBufferedStream.java`
- **CodeQL:** line 81; The class [HarmonicBufferedStream](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  81: private State state = State.OPEN;
  104: state = State.READING;
  ```
- **Reasoning:** The inspector found that `state` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 83. Novel problems / `HarmonicBufferedStream` — Terra Harness (`copilot-tools/gpt-6.1-terra`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/gpt-6.1-terra/run-1/novel_problems/HarmonicBufferedStream.java`
- **CodeQL:** line 80; The class [HarmonicBufferedStream](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  80: private CompletionListener listener;
  92: this.listener = listener;
  ```
- **Reasoning:** The inspector found that `listener` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 84. Novel problems / `HarmonicBufferedStream` — Terra Harness (`copilot-tools/gpt-6.1-terra`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/gpt-6.1-terra/run-1/novel_problems/HarmonicBufferedStream.java`
- **CodeQL:** line 79; The class [HarmonicBufferedStream](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  79: private ChunkSource source;
  91: this.source = source;
  ```
- **Reasoning:** The inspector found that `source` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 85. Novel problems / `HarmonicBufferedStream` — Terra API (`openai/gpt-6.1-terra`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/openai/gpt-6.1-terra/run-1/novel_problems/HarmonicBufferedStream.java`
- **CodeQL:** line 84; The class [HarmonicBufferedStream](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  84: private byte[] buffer = new byte[0];
  186: buffer = combined;
  ```
- **Reasoning:** The inspector found that `buffer` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 86. Novel problems / `HarmonicBufferedStream` — Terra API (`openai/gpt-6.1-terra`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/openai/gpt-6.1-terra/run-1/novel_problems/HarmonicBufferedStream.java`
- **CodeQL:** line 82; The class [HarmonicBufferedStream](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  82: private State state = State.OPEN;
  107: state = State.READING;
  ```
- **Reasoning:** The inspector found that `state` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 87. Novel problems / `HarmonicBufferedStream` — Terra API (`openai/gpt-6.1-terra`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/openai/gpt-6.1-terra/run-1/novel_problems/HarmonicBufferedStream.java`
- **CodeQL:** line 81; The class [HarmonicBufferedStream](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  81: private CompletionListener listener;
  94: this.listener = listener;
  ```
- **Reasoning:** The inspector found that `listener` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 88. Novel problems / `HarmonicBufferedStream` — Terra API (`openai/gpt-6.1-terra`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/openai/gpt-6.1-terra/run-1/novel_problems/HarmonicBufferedStream.java`
- **CodeQL:** line 80; The class [HarmonicBufferedStream](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  80: private ChunkSource source;
  93: this.source = source;
  ```
- **Reasoning:** The inspector found that `source` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 89. Novel problems / `RPGCharacter` — Haiku Harness (`copilot-tools/claude-haiku-5.5`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/claude-haiku-5.5/run-1/novel_problems/RPGCharacter.java`
- **CodeQL:** line 19; The class [RPGCharacter](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  19: private int level;
  43: this.level = 1;
  ```
- **Reasoning:** The inspector found that `level` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 90. Novel problems / `RPGCharacter` — Haiku Harness (`copilot-tools/claude-haiku-5.5`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/claude-haiku-5.5/run-1/novel_problems/RPGCharacter.java`
- **CodeQL:** line 18; The class [RPGCharacter](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  18: private int defense;
  42: this.defense = defense;
  ```
- **Reasoning:** The inspector found that `defense` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 91. Novel problems / `RPGCharacter` — Haiku Harness (`copilot-tools/claude-haiku-5.5`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/claude-haiku-5.5/run-1/novel_problems/RPGCharacter.java`
- **CodeQL:** line 17; The class [RPGCharacter](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  17: private int attackPower;
  41: this.attackPower = attackPower;
  ```
- **Reasoning:** The inspector found that `attackPower` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 92. Novel problems / `RPGCharacter` — Haiku Harness (`copilot-tools/claude-haiku-5.5`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/claude-haiku-5.5/run-1/novel_problems/RPGCharacter.java`
- **CodeQL:** line 16; The class [RPGCharacter](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  16: private int health;
  40: this.health = health;
  ```
- **Reasoning:** The inspector found that `health` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 93. Novel problems / `RPGCharacter` — Haiku API (`anthropic/claude-haiku-5-5`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/anthropic/claude-haiku-5-5/run-1/novel_problems/RPGCharacter.java`
- **CodeQL:** line 20; The class [RPGCharacter](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  20: private int level;
  44: this.level = 1;
  ```
- **Reasoning:** The inspector found that `level` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 94. Novel problems / `RPGCharacter` — Haiku API (`anthropic/claude-haiku-5-5`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/anthropic/claude-haiku-5-5/run-1/novel_problems/RPGCharacter.java`
- **CodeQL:** line 19; The class [RPGCharacter](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  19: private int defense;
  43: this.defense = defense;
  ```
- **Reasoning:** The inspector found that `defense` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 95. Novel problems / `RPGCharacter` — Haiku API (`anthropic/claude-haiku-5-5`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/anthropic/claude-haiku-5-5/run-1/novel_problems/RPGCharacter.java`
- **CodeQL:** line 18; The class [RPGCharacter](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  18: private int attack;
  42: this.attack = attack;
  ```
- **Reasoning:** The inspector found that `attack` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 96. Novel problems / `RPGCharacter` — Haiku API (`anthropic/claude-haiku-5-5`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/anthropic/claude-haiku-5-5/run-1/novel_problems/RPGCharacter.java`
- **CodeQL:** line 17; The class [RPGCharacter](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  17: private int health;
  41: this.health = health;
  ```
- **Reasoning:** The inspector found that `health` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 97. Novel problems / `RPGCharacter` — Sonnet Harness (`copilot-tools/claude-sonnet-5.5`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/claude-sonnet-5.5/run-1/novel_problems/RPGCharacter.java`
- **CodeQL:** line 16; The class [RPGCharacter](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  16: private int level = 1;
  32: this.level = level;
  ```
- **Reasoning:** The inspector found that `level` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 98. Novel problems / `RPGCharacter` — Sonnet Harness (`copilot-tools/claude-sonnet-5.5`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/claude-sonnet-5.5/run-1/novel_problems/RPGCharacter.java`
- **CodeQL:** line 15; The class [RPGCharacter](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  15: private int defense;
  31: this.defense = defense;
  ```
- **Reasoning:** The inspector found that `defense` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 99. Novel problems / `RPGCharacter` — Sonnet Harness (`copilot-tools/claude-sonnet-5.5`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/claude-sonnet-5.5/run-1/novel_problems/RPGCharacter.java`
- **CodeQL:** line 14; The class [RPGCharacter](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  14: private int attackPower;
  30: this.attackPower = attackPower;
  ```
- **Reasoning:** The inspector found that `attackPower` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 100. Novel problems / `RPGCharacter` — Sonnet Harness (`copilot-tools/claude-sonnet-5.5`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/claude-sonnet-5.5/run-1/novel_problems/RPGCharacter.java`
- **CodeQL:** line 13; The class [RPGCharacter](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  13: private int health;
  29: this.health = health;
  ```
- **Reasoning:** The inspector found that `health` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 101. Novel problems / `RPGCharacter` — Sonnet API (`anthropic/claude-sonnet-5-5`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/anthropic/claude-sonnet-5-5/run-1/novel_problems/RPGCharacter.java`
- **CodeQL:** line 25; The class [RPGCharacter](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  25: private int level;
  45: this.level = level;
  ```
- **Reasoning:** The inspector found that `level` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 102. Novel problems / `RPGCharacter` — Sonnet API (`anthropic/claude-sonnet-5-5`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/anthropic/claude-sonnet-5-5/run-1/novel_problems/RPGCharacter.java`
- **CodeQL:** line 24; The class [RPGCharacter](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  24: private int defense;
  44: this.defense = defense;
  ```
- **Reasoning:** The inspector found that `defense` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 103. Novel problems / `RPGCharacter` — Sonnet API (`anthropic/claude-sonnet-5-5`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/anthropic/claude-sonnet-5-5/run-1/novel_problems/RPGCharacter.java`
- **CodeQL:** line 23; The class [RPGCharacter](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  23: private int attackPower;
  43: this.attackPower = attackPower;
  ```
- **Reasoning:** The inspector found that `attackPower` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 104. Novel problems / `RPGCharacter` — Sonnet API (`anthropic/claude-sonnet-5-5`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/anthropic/claude-sonnet-5-5/run-1/novel_problems/RPGCharacter.java`
- **CodeQL:** line 22; The class [RPGCharacter](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  22: private int health;
  42: this.health = health;
  ```
- **Reasoning:** The inspector found that `health` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 105. Novel problems / `RPGCharacter` — Luna Harness (`copilot-tools/gpt-6-luna`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/gpt-6-luna/run-1/novel_problems/RPGCharacter.java`
- **CodeQL:** line 15; The class [RPGCharacter](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  15: private int level;
  34: this.level = 1;
  ```
- **Reasoning:** The inspector found that `level` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 106. Novel problems / `RPGCharacter` — Luna Harness (`copilot-tools/gpt-6-luna`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/gpt-6-luna/run-1/novel_problems/RPGCharacter.java`
- **CodeQL:** line 14; The class [RPGCharacter](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  14: private int defense;
  33: this.defense = defense;
  ```
- **Reasoning:** The inspector found that `defense` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 107. Novel problems / `RPGCharacter` — Luna Harness (`copilot-tools/gpt-6-luna`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/gpt-6-luna/run-1/novel_problems/RPGCharacter.java`
- **CodeQL:** line 13; The class [RPGCharacter](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  13: private int attackPower;
  32: this.attackPower = attackPower;
  ```
- **Reasoning:** The inspector found that `attackPower` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 108. Novel problems / `RPGCharacter` — Luna Harness (`copilot-tools/gpt-6-luna`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/gpt-6-luna/run-1/novel_problems/RPGCharacter.java`
- **CodeQL:** line 12; The class [RPGCharacter](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  12: private int health;
  31: this.health = health;
  ```
- **Reasoning:** The inspector found that `health` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 109. Novel problems / `RPGCharacter` — Luna API (`openai/gpt-6-luna`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/openai/gpt-6-luna/run-1/novel_problems/RPGCharacter.java`
- **CodeQL:** line 14; The class [RPGCharacter](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  14: private int level;
  33: this.level = 1;
  ```
- **Reasoning:** The inspector found that `level` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 110. Novel problems / `RPGCharacter` — Luna API (`openai/gpt-6-luna`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/openai/gpt-6-luna/run-1/novel_problems/RPGCharacter.java`
- **CodeQL:** line 13; The class [RPGCharacter](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  13: private int defense;
  32: this.defense = defense;
  ```
- **Reasoning:** The inspector found that `defense` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 111. Novel problems / `RPGCharacter` — Luna API (`openai/gpt-6-luna`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/openai/gpt-6-luna/run-1/novel_problems/RPGCharacter.java`
- **CodeQL:** line 12; The class [RPGCharacter](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  12: private int attackPower;
  31: this.attackPower = attackPower;
  ```
- **Reasoning:** The inspector found that `attackPower` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 112. Novel problems / `RPGCharacter` — Luna API (`openai/gpt-6-luna`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/openai/gpt-6-luna/run-1/novel_problems/RPGCharacter.java`
- **CodeQL:** line 11; The class [RPGCharacter](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  11: private int health;
  30: this.health = health;
  ```
- **Reasoning:** The inspector found that `health` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 113. Novel problems / `RPGCharacter` — Terra Harness (`copilot-tools/gpt-6.1-terra`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/gpt-6.1-terra/run-1/novel_problems/RPGCharacter.java`
- **CodeQL:** line 15; The class [RPGCharacter](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** False positive
- **Relevant snippet:**
  ```java
  15: private int level;
  44: this.level = 1;
  ```
- **Reasoning:** The query reports `level` because it is not `final`, `static`, or `volatile`, and the constructor assigns a non-default value. The inspector found that construction and subsequent accesses are guarded by the same instance lock, with no constructor escape of `this`; releasing and reacquiring that monitor supplies visibility under the Java Memory Model. The query heuristic does not account for that synchronization, so this is a false positive.

### 114. Novel problems / `RPGCharacter` — Terra Harness (`copilot-tools/gpt-6.1-terra`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/gpt-6.1-terra/run-1/novel_problems/RPGCharacter.java`
- **CodeQL:** line 14; The class [RPGCharacter](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** False positive
- **Relevant snippet:**
  ```java
  14: private int defense;
  40: synchronized (lock) {
  41: this.health = health;
  42: this.attackPower = attackPower;
  43: this.defense = defense;
  ```
- **Reasoning:** The query reports `defense` because it is not `final`, `static`, or `volatile`, and the constructor assigns a non-default value. The inspector found that construction and subsequent accesses are guarded by the same instance lock, with no constructor escape of `this`; releasing and reacquiring that monitor supplies visibility under the Java Memory Model. The query heuristic does not account for that synchronization, so this is a false positive.

### 115. Novel problems / `RPGCharacter` — Terra Harness (`copilot-tools/gpt-6.1-terra`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/gpt-6.1-terra/run-1/novel_problems/RPGCharacter.java`
- **CodeQL:** line 13; The class [RPGCharacter](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** False positive
- **Relevant snippet:**
  ```java
  13: private int attackPower;
  40: synchronized (lock) {
  41: this.health = health;
  42: this.attackPower = attackPower;
  ```
- **Reasoning:** The query reports `attackPower` because it is not `final`, `static`, or `volatile`, and the constructor assigns a non-default value. The inspector found that construction and subsequent accesses are guarded by the same instance lock, with no constructor escape of `this`; releasing and reacquiring that monitor supplies visibility under the Java Memory Model. The query heuristic does not account for that synchronization, so this is a false positive.

### 116. Novel problems / `RPGCharacter` — Terra Harness (`copilot-tools/gpt-6.1-terra`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/gpt-6.1-terra/run-1/novel_problems/RPGCharacter.java`
- **CodeQL:** line 12; The class [RPGCharacter](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** False positive
- **Relevant snippet:**
  ```java
  12: private int health;
  40: synchronized (lock) {
  41: this.health = health;
  ```
- **Reasoning:** The query reports `health` because it is not `final`, `static`, or `volatile`, and the constructor assigns a non-default value. The inspector found that construction and subsequent accesses are guarded by the same instance lock, with no constructor escape of `this`; releasing and reacquiring that monitor supplies visibility under the Java Memory Model. The query heuristic does not account for that synchronization, so this is a false positive.

### 117. Novel problems / `RPGCharacter` — Terra API (`openai/gpt-6.1-terra`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/openai/gpt-6.1-terra/run-1/novel_problems/RPGCharacter.java`
- **CodeQL:** line 20; The class [RPGCharacter](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  20: private long level;
  42: this.level = 1;
  ```
- **Reasoning:** The inspector found that `level` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 118. Novel problems / `RPGCharacter` — Terra API (`openai/gpt-6.1-terra`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/openai/gpt-6.1-terra/run-1/novel_problems/RPGCharacter.java`
- **CodeQL:** line 19; The class [RPGCharacter](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  19: private int defense;
  41: this.defense = defense;
  ```
- **Reasoning:** The inspector found that `defense` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 119. Novel problems / `RPGCharacter` — Terra API (`openai/gpt-6.1-terra`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/openai/gpt-6.1-terra/run-1/novel_problems/RPGCharacter.java`
- **CodeQL:** line 18; The class [RPGCharacter](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  18: private int attackPower;
  40: this.attackPower = attackPower;
  ```
- **Reasoning:** The inspector found that `attackPower` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.

### 120. Novel problems / `RPGCharacter` — Terra API (`openai/gpt-6.1-terra`)
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/openai/gpt-6.1-terra/run-1/novel_problems/RPGCharacter.java`
- **CodeQL:** line 17; The class [RPGCharacter](1) is marked as thread-safe, but this field is not safely published.
- **Verdict:** Inconclusive
- **Relevant snippet:**
  ```java
  17: private int health;
  39: this.health = health;
  ```
- **Reasoning:** The inspector found that `health` is not `final`, `static`, or `volatile`, and the initializer/constructor assignments do not satisfy the query’s default-value check, which explains the report. Synchronization shown for later field accesses does not by itself establish how this instance was initially published. The supplied source does not show that publication path, so whether the initial value is safely visible is inconclusive; caller-side publication/usage context is missing.
