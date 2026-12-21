@RPGCharacter.ThreadSafe
public class RPGCharacter {
    @interface ThreadSafe {}


    private static final int MAX_HEALTH = 100;
    private static final long EXPERIENCE_FOR_LEVEL_UP = 100;
    private static final int XP_FOR_KILL = 10;

    // Unique, immutable identifier for deadlock prevention
    private final long id;
    private static long nextId = 0;

    // Character state (must be protected by synchronization)
    private String name;
    private int health;
    private final int initialAttack;
    private final int initialDefense;
    private volatile int attackPower; // Includes base + level bonuses
    private volatile int defense;     // Includes base + level bonuses
    private int level;
    private long experience;
    private volatile boolean isAlive;

    // --- Inner Helper Classes for Encounters and Snapshots ---

    /**
     * Represents a point-in-time, immutable snapshot of the character's relevant state.
     */
    public static class CharacterSnapshot {
        private final String name;
        private final long id;
        private final int health;
        private final int attackPower;
        private final int defense;
        private final int level;
        private final long experience;
        private final boolean alive;

        public CharacterSnapshot(String name, long id, int health, int attackPower, int defense, int level, long experience, boolean alive) {
            this.name = name;
            this.id = id;
            this.health = health;
            this.attackPower = attackPower;
            this.defense = defense;
            this.level = level;
            this.experience = experience;
            this.alive = alive;
        }

        public String getName() { return name; }
        public long getId() { return id; }
        public int getHealth() { return health; }
        public int getAttackPower() { return attackPower; }
        public int getDefense() { return defense; }
        public int getLevel() { return level; }
        public long getExperience() { return experience; }
        public boolean isAlive() { return alive; }

        @Override
        public String toString() {
            return "Snapshot{" +
                    "name='" + name + '\'' +
                    ", health=" + health +
                    ", level=" + level +
                    ", exp=" + experience +
                    ", alive=" + alive +
                    '}';
        }
    }

    /**
     * Represents the result of an encounter, including damage dealt and final states.
     */
    public static class EncounterResult {
        private final int damageDealtToTarget;
        private final boolean targetDied;
        private final CharacterSnapshot selfAfterEncounter;
        private final CharacterSnapshot targetAfterEncounter;

        public EncounterResult(int damageDealtToTarget, boolean targetDied, CharacterSnapshot selfAfterEncounter, CharacterSnapshot targetAfterEncounter) {
            this.damageDealtToTarget = damageDealtToTarget;
            this.targetDied = targetDied;
            this.selfAfterEncounter = selfAfterEncounter;
            this.targetAfterEncounter = targetAfterEncounter;
        }

        public int getDamageDealtToTarget() { return damageDealtToTarget; }
        public boolean wasTargetDead(RPGCharacter target) { return target == null || !target.isAlive(); }
        public CharacterSnapshot getSelfAfterEncounter() { return selfAfterEncounter; }
        public CharacterSnapshot getTargetAfterEncounter() { return targetAfterEncounter; }
    }

    // --- Constructor and Core Logic ---

    /**
     * Constructs an RPGCharacter.
     * @param name Nonempty name.
     * @param health Initial health (1-100).
     * @param attack Base attack power.
     * @param defense Base defense value.
     */
    public RPGCharacter(String name, int health, int attack, int defense) {
        if (name == null || name.length() == 0) throw new IllegalArgumentException("Name cannot be empty.");
        if (health < 1 || health > 100) throw new IllegalArgumentException("Health must be between 1 and 100.");
        if (attack < 0 || defense < 0) throw new IllegalArgumentException("Attack and Defense cannot be negative.");

        this.name = name;
        this.id = nextId++; // Assign unique, sequential ID
        this.initialAttack = attack;
        this.initialDefense = defense;
        this.attackPower = initialAttack;
        this.defense = defense;
        this.health = health;
        this.level = 1;
        this.experience = 0;
        this.isAlive = true; // Starts alive

        // Note: Stats are set to base values here, level bonuses will be calculated on use.
    }

    /**
     * Ensures synchronization for all state-mutating operations involving this character.
     * Uses the object monitor of 'this'.
     */
    private synchronized void checkAliveAndMutate(Runnable action) {
        if (!isAlive) {
            throw new IllegalStateException("Character is dead.");
        }
        action.run();
    }

    /**
     * Helper to safely calculate attack power and defense based on current level.
     */
    private void applyLevelModifiers() {
        // Recalculates power/defense based on current level, but does not change health.
        // This must be called before an encounter to reflect the current state variables (level, etc.).
        this.attackPower = this.initialAttack + (this.level - 1) * 2;
        this.defense = this.initialDefense + (this.level - 1);
    }

    /**
     * Gains experience points and handles level up progression atomically.
     * Must be called while holding the lock on this instance (`this`).
     */
    private void gainExperienceInternal(long amount) {
        if (amount <= 0) return;

        this.experience += amount;
        int levelUps = (int) (this.experience / EXPERIENCE_FOR_LEVEL_UP);
        if (levelUps > 0) {
            this.experience %= EXPERIENCE_FOR_LEVEL_UP;
            for (int i = 0; i < levelUps; i++) {
                this.level++;
            }
        }
    }

    // --- Public API Methods ---

    /**
     * Attempts an atomic, ordered attack encounter.
     * Implements a deadlock-free protocol using ID comparison (ordering lock).
     * @param other The target character.
     * @return EncounterResult detailing the outcome.
     */
    public EncounterResult attack(RPGCharacter other) {
        if (other == null) throw new IllegalArgumentException("Target cannot be null.");
        if (this.equals(other)) throw new IllegalArgumentException("Cannot attack self.");

        // Deadlock-free protocol: Always acquire locks in ascending ID order.
        RPGCharacter self = this;
        RPGCharacter target = other;

        // Determine lock acquisition order based on IDs. This ensures consistent ordering for reciprocal calls.
        RPGCharacter firstLocker = (self.id < target.id) ? self : target;
        RPGCharacter secondLocker = (self.id < target.id) ? target : self;

        synchronized (firstLocker) {
            synchronized (secondLocker) {
                // Now both objects are locked in guaranteed order. Perform the encounter simulation safely.

                // 1. Check initial states (must be alive to proceed)
                if (!self.isAlive || !target.isAlive) {
                    // If either is already dead, the encounter is void and returns immediately.
                    return new EncounterResult(0, false, snapshot(), snapshot());
                }

                // 2. Read current attributes (Snapshot taken before mutation)
                // Apply level bonuses immediately before encounter calculation to use current stats.
                self.applyLevelModifiers();
                target.applyLevelModifiers();

                final int attackerPower = self.attackPower;
                final int defenderDefense = target.defense;

                // Compute damage: max(0, attackerPower - targetDefense)
                int rawDamage = Math.max(0, attackerPower - defenderDefense);
                
                // 3. Apply damage (must check if target was already dead from previous turn, though unlikely here)
                if (!target.isAlive) {
                     return new EncounterResult(0, false, snapshot(), target.snapshot()); // Should not happen if checks passed
                }

                int previousHealth = target.health;
                int newHealth = Math.max(0, target.health - rawDamage);

                // Track death transition and reward
                boolean causedDeath = previousHealth > 0 && newHealth <= 0;

                // Apply damage mutation
                target.health = newHealth;
                self.health -= 0; // Attacker doesn't take damage in this model, but we must ensure state consistency.
                // Note: The problem description implies a unidirectional attack phase, so only target health changes here.

                // 4. Handle rewards (XP)
                if (causedDeath) {
                    // Attacker gains XP reward upon killing blow.
                    self.gainExperienceInternal(XP_FOR_KILL);
                }

                // 5. Final State Capture (Post-Encounter)
                self.applyLevelModifiers(); // Update self stats after potential level up occurred during gainExperienceInternal
                target.applyLevelModifiers(); // Update target stats if they gained XP somehow (they shouldn't in this call)

                CharacterSnapshot selfSnap = self.snapshot();
                CharacterSnapshot targetSnap = target.snapshot();

                // 6. Finalization Check (Post-Encounter Status)
                if (newHealth <= 0 && target.isAlive) {
                    // This state should not be reachable if health decreases to <= 0, but defensive programming:
                    target.isAlive = false;
                } else if (newHealth > 0 && !target.isAlive) {
                    // If target was marked dead but wasn't, mark them alive (highly unlikely path)
                    target.isAlive = true;
                }

                return new EncounterResult(rawDamage, causedDeath, selfSnap, targetSnap);
            }
        }
    }

    /**
     * Restores health atomically, capped at MAX_HEALTH.
     * @return The resulting health value.
     */
    public synchronized int heal() {
        if (!isAlive) return 0;

        int oldHealth = this.health;
        // Restore up to 10 health, capped at MAX_HEALTH
        this.health = Math.min(MAX_HEALTH, this.health + 10);
        return this.health;
    }

    /**
     * Gains experience points for a living character.
     * This operation is synchronized on 'this' to ensure atomic XP addition and level checks.
     * @param amount Nonnegative experience points.
     * @throws IllegalStateException if the character is dead.
     */
    public synchronized void gainExperience(long amount) {
        if (!isAlive) {
            throw new IllegalStateException("Cannot gain experience; character is dead.");
        }
        if (amount < 0) throw new IllegalArgumentException("Experience amount must be nonnegative.");

        // Gain experience handles the internal updates atomically while holding the lock
        gainExperienceInternal(amount);

        // Ensure stats reflect any level up that occurred immediately after XP gain
        applyLevelModifiers();
    }

    /**
     * Provides a completely detached, coherent view of the character's current state.
     * Reads are synchronized only to ensure that the values read represent a single, consistent point in time.
     * @return A snapshot object.
     */
    public CharacterSnapshot snapshot() {
        // We must synchronize to ensure that we read all interdependent variables (health, level, exp)
        // at a moment where they are logically consistent relative to each other.
        synchronized (this) {
            applyLevelModifiers(); // Ensure current attack/defense are correct before reading volatile state
            return new CharacterSnapshot(
                    this.name, this.id, this.health, this.attackPower, this.defense,
                    this.level, this.experience, this.isAlive);
        }
    }

    // --- Equality and Identity ---

    /**
     * Compares based on ID, which is unique and matches the contract requirement for identity.
     */
    public boolean equals(Object obj) {
        if (this == obj) return true;
        if (!(obj instanceof RPGCharacter)) return false;
        RPGCharacter other = (RPGCharacter) obj;
        // Use IDs for true identity comparison in transactional/encounter logic contexts.
        return this.id == other.id;
    }

    /**
     * HashCode based on the unique ID.
     */
    public int hashCode() {
        return Integer.hashCode(this.id);
    }

    // --- Internal Testing/Utility Methods (Not part of required public contract but useful for completeness) ---

    // Expose state accessors used by the encounter result constructor, but relying on snapshot() for external users.
    protected String getName() { return this.name; }
    protected boolean isAliveInternal() { return this.isAlive; }

}
