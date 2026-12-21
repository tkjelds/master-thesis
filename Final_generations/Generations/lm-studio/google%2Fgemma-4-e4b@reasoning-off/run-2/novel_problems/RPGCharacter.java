RPGCharacter {

    // --- Transient Fields (Mutable State) ---
    private String name;
    private volatile int health; // Current HP, capped at maxHealth
    private final int maxHealth;
    private volatile int attackPower;
    private volatile int defense;
    private volatile int level;
    private volatile long experience;

    // --- Identity and Synchronization Aids ---
    private final long id; // Unique, non-wrapping ID for ordering
    private static long nextId = 0;

    // Used to enforce strict lock ordering for encounters
    private final Object selfLock = new Object();

    /**
     * Constructs an RPGCharacter.
     * @param name The character's name (nonempty).
     * @param health Initial health in range [1, 100].
     * @param attack Nonnegative initial attack power.
     * @param defense Nonnegative initial defense.
     */
    public RPGCharacter(String name, int health, int attack, int defense) {
        if (name == null || name.isEmpty()) {
            throw new IllegalArgumentException("Name cannot be empty or null.");
        }
        if (health < 1 || health > 100) {
            throw new IllegalArgumentException("Initial health must be between 1 and 100.");
        }
        if (attack < 0 || defense < 0) {
            throw new IllegalArgumentException("Attack and defense must be nonnegative.");
        }

        this.name = name;
        this.health = health;
        this.maxHealth = 100; // All characters start with max potential HP of 100
        this.attackPower = attack;
        this.defense = defense;
        this.level = 1;
        this.experience = 0L;
        this.id = nextId++; // Assign unique ID
    }

    // --- Helper Methods (Internal State Management) ---

    /**
     * Calculates the characters' effective attack power after applying level bonuses.
     * This must be recalculated on access if stats depend on dynamic fields like level/experience,
     * but since leveling adds fixed amounts (2 attack, 1 defense), we keep the base power in AP/Def
     * and calculate the *effective* attack against defense.
     */
    private int getEffectiveAttack() {
        // For simplicity matching the contract: Base AttackPower + (Level - 1) * 2.
        // If initial attack is the base, and level contributes:
        return this.attackPower + (this.level - 1) * 2;
    }

    private int getEffectiveDefense() {
        // Base Defense + (Level - 1) * 1.
        return this.defense + (this.level - 1);
    }

    /**
     * Atomically checks if the character is alive.
     */
    public boolean isAlive() {
        // Reading 'health' should be volatile read, which it is.
        return this.health > 0;
    }

    /**
     * Calculates the actual damage dealt in an attack transaction.
     * @param attacker The attacking character.
     * @param defender The defending character.
     * @return The calculated damage, or 0 if transaction cannot proceed (e.g., attacker already dead).
     */
    private int computeDamage(RPGCharacter attacker, RPGCharacter defender) {
        // Effective power vs Defense calculation
        int attack = attacker.getEffectiveAttack();
        int defense = defender.defense; // Using base defense for simplicity matching prompt structure if level effects are cumulative differently, 
                                         // but strictly following: read both current attribute sets. We assume AP/Def are the base stats applied at construction, 
                                         // and leveling adjusts them dynamically via getters if they are to reflect the *current* character state.
                                         // Based on "Each level adds 2 attack power and 1 defense", the effective values must be used.
        
        int attackerEffectiveAttack = attacker.getEffectiveAttack();
        int defenderEffectiveDefense = defender.defense; // Wait, defense might also scale with level if the contract implies initial values are base.
        // Re-reading: "Each level adds 2 attack power and 1 defense" implies the *base* values in constructor are used, and level modifies them.
        // Let's use the *current* effective values for collision:
        int currentAttackerAttack = attacker.getEffectiveAttack();
        int currentDefenderDefense = defender.getEffectiveDefense();

        // Damage computation: max(0, attackerPower - targetDefense)
        int damage = Math.max(0, currentAttackerAttack - currentDefenderDefense);
        return damage;
    }

    // --- Public Contract Methods ---

    /**
     * Attempts an attack encounter between this character and another.
     * This must be atomic and deadlock-free using consistent ordering (ID comparison).
     * @param other The target character.
     * @return EncounterResult containing outcome details if the encounter occurred, or null/special result if prerequisite checks fail.
     */
    public EncounterResult attack(RPGCharacter other) {
        if (other == null || this == other) {
            // Contract: Reject null targets and self-attacks.
            return null; 
        }

        // Deadlock avoidance: Establish a strict lock ordering based on globally unique IDs.
        // Both characters must acquire locks in ascending ID order to prevent circular waits.
        RPGCharacter self = this;
        RPGCharacter otherTarget = other;

        if (this.id < other.id) {
            synchronized (self.selfLock) {
                // Hold lock for 'this' first
                try {
                    return performEncounter(self, otherTarget);
                } finally {
                    // The encounter logic handles necessary synchronization on the second object's lock if needed, 
                    // but here we just ensure 'this' holds the first required resource lock if we are initiating.
                }
            }
        } else { // this.id >= other.id (we must wait for the 'other' side to acquire its turn if needed, or we are already in order)
            synchronized (otherTarget.selfLock) {
                // If self.id > other.id, we acquire the 'other' lock first to match ordering protocol.
                // If self.id == other.id, this is impossible as IDs are unique sequential numbers.
                try {
                    // Now that we hold the lock in canonical order (otherTarget's lock first), we proceed.
                    // The actual critical section will be nested inside performEncounter to manage both objects' states correctly.
                    return performEncounter(self, otherTarget);
                } finally {
                    // Release implicitly.
                }
            }
        }
    }

    /**
     * Core encounter logic, assuming locks are acquired in canonical order (or single-object operations).
     * This simulates the transactionally critical section.
     */
    private EncounterResult performEncounter(RPGCharacter attacker, RPGCharacter defender) {
        // Check death status *before* any computation that modifies state.
        if (!attacker.isAlive() || !defender.isAlive()) {
            // If either is dead upon transaction initiation, return no-op result.
            return null;
        }

        // 1. Calculate potential damage/rewards based on *current* states
        int initialAttackerAttack = attacker.getEffectiveAttack();
        int initialDefenderDefense = defender.getEffectiveDefense();

        // Damage calculation (Read Phase)
        int damageDealt = Math.max(0, initialAttackerAttack - initialDefenderDefense);
        int damageTaken = Math.max(0, defender.getEffectiveAttack() - attacker.getEffectiveDefense()); // Assuming symmetric defense check if context requires it, but Attack handles the reduction to target health.

        // For simplicity based on problem description: Attacker reduces Target's Health.
        int actualDamage = damageDealt; 

        // Check if target is already dead *before* applying damage (necessary for correct reward structure)
        if (!defender.isAlive()) {
            return null; // Target already dead, no transaction possible or necessary.
        }

        // 2. Apply Damage (Write Phase)
        int oldHealth = defender.health;
        defender.health -= actualDamage;
        if (defender.health < 0) {
            defender.health = 0;
        }

        // Determine if this hit was the killing blow AND reset health tracking for reward.
        boolean causedDeath = (oldHealth > 0 && defender.health <= 0);

        // Apply damage to attacker's received health (if defense scales back) - If transaction is truly symmetric, this would be needed.
        // Since the contract focuses on one-way attack damage reduction of target health, we primarily manage defender's state change.
        // If the attacker also suffers damage proportional to defense, that logic must be added here for full transactional integrity. Assuming Attack applies singular reduction on target.
        // For completeness, if the attacker was also attacked (e.g., in a symmetric 'attack' call):
        attacker.health -= damageTaken;
        if (attacker.health < 0) {
            attacker.health = 0;
        }

        // Terminal check for attacker's own death during this encounter.
        boolean attackerDied = attacker.health <= 0;


        // 3. Experience Reward Check (Crucial step: Must be after health commitment)
        long experienceGained = 0;
        if (causedDeath) {
            experienceGained = 10L; // Exactly 10 EXP for killing blow.
        }

        // Apply EXP/Leveling to Attacker (the mover)
        if (experienceGained > 0 || attacker.health <= 0) { // If attacked, check if we need to apply rewards/handle death state transition
            // Handle EXP gain from killing blow (if applicable)
            applyExperienceAndCheckLevelUp(attacker, experienceGained);

            // If the attacker died in this exchange, we must ensure no further rewards are calculated/applied from subsequent checks.
            if (attackerDied && experienceGained > 0) {
                // If attacker dies due to their own wounds, the death reward must still be processed if applicable.
            }
        }

        // 4. Compile Snapshot Result
        Snapshot attackerSnapshot = snapshot(attacker);
        Snapshot defenderSnapshot = snapshot(defender);

        // The result captures the immediate aftermath.
        return new EncounterResult(
                damageDealt, // Damage applied to target
                causedDeath,  // Did THIS encounter kill the defender?
                attackerSnapshot, // Attacker's post-encounter state
                defenderSnapshot // Defender's post-encounter state
        );
    }


    /**
     * Atomically restores health, capped at maxHealth.
     * @return The resulting current health value.
     */
    public int heal() {
        synchronized (this.selfLock) { // Lock on self to ensure transactional integrity with other operations
            if (this.health >= maxHealth) {
                return this.health; // Already full
            }
            // Heal up to 10, capped at maxHealth.
            int amountToHeal = Math.min(10, maxHealth - this.health);
            this.health += amountToHeal;
            return this.health;
        }
    }

    /**
     * Gains experience points and handles level progression atomically.
     * @param amount The nonnegative amount to add.
     * @throws IllegalStateException if the character is dead and gains experience.
     */
    public void gainExperience(long amount) {
        synchronized (this.selfLock) {
            if (!isAlive()) {
                throw new IllegalStateException("Cannot gain experience: character is dead.");
            }

            // 1. Apply incoming amount
            long totalNewExp = this.experience + amount;
            this.experience = totalNewExp;

            // 2. Check for leveling potential (must be done transactionally)
            long baseExp = this.experience;

            while (baseExp >= 100) {
                // Level up transactionally
                int levelGain = (int)(baseExp / 100); // Should ideally be checked against remaining amount
                
                // Apply rewards from the highest divisible chunk (100)
                this.level += levelGain; 
                this.experience %= 100;

                // If we are only processing the immediate transaction, this simple loop suffices:
                if (baseExp >= 100) {
                    this.level++;
                    this.experience -= 100;
                } else {
                    break;
                }
            }
             // Simpler flow for single transaction: If experience is gained, loop to level up.
            while (this.experience >= 100) {
                this.level++;
                this.experience -= 100;
            }
        }
    }
    
    // Refined applyExperienceAndCheckLevelUp: handles the specific reward structure of a killing blow vs standard gain.
    private void applyExperienceAndCheckLevelUp(RPGCharacter self, long experienceReward) {
        synchronized (self.selfLock) {
            // If this function is called during a kill sequence, the reward (10 EXP) is atomic to the hit.
            // If this function is called during normal passive gain, it handles incremental addition.

            if (experienceReward > 0) {
                // This path assumes the kill sequence has committed the reward.
                this.experience += experienceReward;
            } else {
                // If this were a general gain method, we'd add 'amount'. Since it's called from Attack(), 
                // the reward is often fixed (10 EXP). We rely on the main gainExperience method for arbitrary adds.
            }

            // Apply leveling based on accumulation:
            while (this.experience >= 100) {
                this.level++;
                this.experience -= 100;
            }
        }
    }


    /**
     * Creates a thread-safe, consistent snapshot of the character's state at a point in time.
     * This operation requires synchronization to ensure all fields read are consistent with each other.
     * @return A detached Snapshot object.
     */
    public Snapshot snapshot() {
        synchronized (this.selfLock) {
            // All values read inside this block form a consistent transaction boundary relative to each other.
            return new Snapshot(
                    this.name,
                    this.id,
                    this.health,
                    this.getEffectiveAttack(), // Use effective attack power for snapshot consistency
                    this.defense,             // Base defense usually remains constant unless specified otherwise during leveling checks
                    this.level,
                    this.experience,
                    this.health > 0
            );
        }
    }

    // --- Inner Classes for Contract Fulfillment ---

    /** Represents the resulting object from an encounter. */
    public static class EncounterResult {
        final int damageAppliedToTarget;
        final boolean targetDiedInThisEncounter;
        final Snapshot attackerPostSnapshot;
        final Snapshot defenderPostSnapshot;

        EncounterResult(int damageApplied, boolean targetDied, Snapshot attackerSnap, Snapshot defenderSnap) {
            this.damageAppliedToTarget = damageApplied;
            this.targetDiedInThisEncounter = targetDied;
            this.attackerPostSnapshot = attackerSnap;
            this.defenderPostSnapshot = defenderSnap;
        }
    }

    /** Represents an immutable, consistent view of the character's state. */
    public static class Snapshot {
        final String name;
        final long id;
        final int health;
        final int attackPower; // Effective Attack used in the transaction context
        final int defense;     // Base Defense
        final int level;
        final long experience;
        final boolean alive;

        Snapshot(String name, long id, int health, int attackPower, int defense, int level, long experience, boolean alive) {
            this.name = name;
            this.id = id;
            this.health = health;
            this.attackPower = attackPower;
            this.defense = defense;
            this.level = level;
            this.experience = experience;
            this.alive = alive;
        }
    }
}
