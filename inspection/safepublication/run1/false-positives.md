# Confirmed false positives — run 1

This file contains only the four findings assessed as false positives. All four
are from **Novel problems / `RPGCharacter`**, Harness model
`copilot-tools/gpt-6.1-terra`, source:
`Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/gpt-6.1-terra/run-1/novel_problems/RPGCharacter.java`.
The other findings are not included or reclassified here.

## Why these alerts are false positives

The query reports a field unless it is `final`, `static`, or `volatile`, or all
assignments it considers in the field initializer and declaring-class
constructors assign the Java default value
(`pipeline/analysis/codeql/queries/SafePublication.ql:57-68`). These four
mutable `int` fields are assigned non-default values in the constructor, so
they fail that heuristic.

The source nevertheless protects their initialization and use with the same
per-instance monitor. The constructor writes all four fields inside
`synchronized (lock)` at lines 40-46; `lock` itself is a `final` field (line
8). Methods that use them acquire that same
lock: for example, `snapshot()` at lines 112-114, `heal()` at lines 90-97,
`gainExperience()` at lines 99-109, and `attack()` acquires both characters'
locks at lines 60-61 before reading or updating their state. The constructor
does not publish `this` while initialization is in progress.

**Concrete example:** for `health`, the constructor assigns the validated
nonzero argument while holding `lock` (lines 40-41). A later call to
`snapshot()` acquires that same lock before reading the health value through
`snapshotLocked()` (lines 112-114, 144-147). The constructor's monitor unlock
happens-before that later monitor lock, so the initialized value is visible to
the snapshot operation. `attack()` similarly acquires both objects' locks
before reading `health`, `attackPower`, and `defense` (lines 60-76). The query
does not account for these synchronization guarantees; that is why the
non-default constructor assignments are reported even though these fields are
safely accessed in the supplied class. A useful contrast is `experience`,
assigned `0` under the same lock at line 45: the query's default-value rule
exempts it, while `health` is reported because its constructor value is
nonzero. Their monitor protection is the same.

## Individual findings

### 1. `health`

- **Category / problem:** Novel problems / `RPGCharacter`
- **Client/model:** Harness / `copilot-tools/gpt-6.1-terra`
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/gpt-6.1-terra/run-1/novel_problems/RPGCharacter.java`
- **CodeQL:** `java/safe-publication`, line 12
- **Verdict:** False positive
- **Relevant snippet:**
  ```java
  8   private final Object lock = new Object();
  12  private int health;
  40  synchronized (lock) {
  41      this.health = health;
  46  }
  91  synchronized (lock) {
  92      if (health > 0) {
  113 synchronized (lock) {
  114     return snapshotLocked();
  ```
- **Reasoning:** `health` is neither `final`, `static`, nor `volatile`; its
  constructor assignment is the non-default `health` argument (validated to
  be in `1..100` at lines 25-26), so the query reports it. The constructor
  writes it under `lock`; `heal()` and `snapshot()` read it under that same
  lock. `attack()` also reads and updates this and the target's health while
  holding both object locks. The monitor handoff makes the initialized value
  visible to those operations, so the alert is a false positive.

### 2. `attackPower`

- **Category / problem:** Novel problems / `RPGCharacter`
- **Client/model:** Harness / `copilot-tools/gpt-6.1-terra`
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/gpt-6.1-terra/run-1/novel_problems/RPGCharacter.java`
- **CodeQL:** `java/safe-publication`, line 13
- **Verdict:** False positive
- **Relevant snippet:**
  ```java
  13  private int attackPower;
  40  synchronized (lock) {
  42      this.attackPower = attackPower;
  46  }
  60  synchronized (first.lock) {
  61      synchronized (second.lock) {
  66          int potentialDamage = attackPower - other.defense;
  ```
- **Reasoning:** `attackPower` is not `final`, `static`, or `volatile`, and its
  constructor assignment can be nonzero, rather than the `int` default `0`.
  This triggers the query's heuristic. The constructor assigns it under
  `lock`; `attack()` reads it while holding this character's lock, and
  experience updates and snapshots also run under the lock. The monitor
  synchronization provides visibility and protects the field's later
  accesses, making this a false positive.

### 3. `defense`

- **Category / problem:** Novel problems / `RPGCharacter`
- **Client/model:** Harness / `copilot-tools/gpt-6.1-terra`
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/gpt-6.1-terra/run-1/novel_problems/RPGCharacter.java`
- **CodeQL:** `java/safe-publication`, line 14
- **Verdict:** False positive
- **Relevant snippet:**
  ```java
  14  private int defense;
  40  synchronized (lock) {
  43      this.defense = defense;
  46  }
  60  synchronized (first.lock) {
  61      synchronized (second.lock) {
  66          int potentialDamage = attackPower - other.defense;
  ```
- **Reasoning:** `defense` is not `final`, `static`, or `volatile`; the
  constructor assigns the caller-provided value, which need not be the
  primitive default `0`. The query therefore reports it. That assignment is
  inside `synchronized (lock)`, and `attack()` reads both characters'
  defenses while holding both corresponding locks. Experience updates and
  snapshots use the same per-instance lock as well. Those monitor operations
  ensure visibility and safe access, so this is a false positive.

### 4. `level`

- **Category / problem:** Novel problems / `RPGCharacter`
- **Client/model:** Harness / `copilot-tools/gpt-6.1-terra`
- **Source:** `Generations/date:2026-11-04T10-00-bw9bwb8e/copilot-tools/gpt-6.1-terra/run-1/novel_problems/RPGCharacter.java`
- **CodeQL:** `java/safe-publication`, line 15
- **Verdict:** False positive
- **Relevant snippet:**
  ```java
  15  private int level;
  40  synchronized (lock) {
  44      this.level = 1;
  46  }
  104 synchronized (lock) {
  108     applyExperienceUpdate(calculateExperienceUpdate(amount));
  130     level + (int) levelsGained,
  138     level = update.level;
  146     name, id, health, attackPower, defense, level, experience, health > 0
  ```
- **Reasoning:** `level` is not `final`, `static`, or `volatile`, and its
  constructor assignment is `1`, not the `int` default `0`; that explains the
  alert. The assignment occurs while holding `lock`. Reads and updates of
  `level` occur in operations guarded by the same lock, including
  `gainExperience()` and `snapshot()`. Releasing and reacquiring that monitor
  makes the constructor value visible to those operations, so this is a false
  positive.
