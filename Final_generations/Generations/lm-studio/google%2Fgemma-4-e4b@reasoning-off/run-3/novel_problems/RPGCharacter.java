RPGCharacter {

    // --- Transient State Variables ---
    private volatile boolean isAlive;
    private int currentHealth;
    private final int maxHealth;
    private long experience;
    private int level;

    // Attributes that scale with Level
    private int baseAttackPower;
    private int baseDefense;

    // Immutable Identity and Constructor Inputs
    private final String name;
    private final long uniqueId; // Unique ID for ordering/identification

    // --- Constants and Rewards ---
    private static final int BASE_ATTACK_PER_LEVEL = 2;
    private static final int BASE_DEFENSE_PER_LEVEL = 1;
    private static final int EXPERIENCE_PER_LEVELUP = 100;
    private static final long XP_REWARD_KILL = 10;

    /**
     * Constructs a new RPGCharacter.
     * @param name The character's unique name.
     * @param health Initial health (1-100).
     * @param attack Base attack power (nonnegative).
     * @param defense Base defense (nonnegative).
     */
    public RPGCharacter(String name, int health, int attack, int defense) {
        if (name == null || name.isEmpty()) {
            throw new IllegalArgumentException("Name cannot be null or empty.");
        }
        if (health < 1 || health > 100) {
            throw new IllegalArgumentException("Health must be between 1 and 100.");
        }
        if (attack < 0 || defense < 0) {
            throw new IllegalArgumentException("Attack and Defense must be nonnegative.");
        }

        this.name = name;
        this.uniqueId = System.nanoTime() + Thread.currentThread().getId(); // Simple unique ID generation for demonstration
        this.maxHealth = 100;
        this.currentHealth = health > this.maxHealth ? this.maxHealth : health;
        this.isAlive = true;

        // Initial stats start based on inputs, assuming these are base stats before Level 1 calculation kicks in.
        // Since the contract implies constructor inputs define initial state, we treat them as Level 1 stats.
        this.baseAttackPower = attack;
        this.baseDefense = defense;

        this.level = 1;
        this.experience = 0; // Experience accumulation starts from zero.

        // Calculate initial effective stats based on Level 1 (if inputs were meant to be base before level calculation)
        // Since the problem implies constructor defines starting state (Level 1, Exp 0), we keep base inputs as current effective stats for Lvl 1.
    }

    // --- Private Helper Methods ---

    /**
     * Calculates the current effective attack power of this character.
     */
    private int getAttackPower() {
        // Base attack + (Level - 1) * Scaling factor per level.
        // Assuming constructor inputs ARE the Level 1 stats, then scaling applies on top of that.
        // Re-interpreting based on standard RPG convention: constructor inputs are base, and leveling adds bonuses.
        // If constructor input 'attack' is the absolute Lvl 1 attack:
        return baseAttackPower + (level - 1) * BASE_ATTACK_PER_LEVEL;
        // However, the contract says: "Each level adds 2 attack power and 1 defense".
        // If constructor inputs are the *base* before level up, and Lvl 1 has 0 bonus:
        // Let's assume inputs are the absolute stats for Lvl 1. If so, we must track how much of the input is level-dependent vs base.
        // To satisfy "Each level adds 2 attack power and 1 defense", we assume inputs are the starting point, and subsequent levels stack.
        // If Lvl 1 starts with baseAttackPower, then total attack = baseAttackPower + (level - 1) * scaling.
        // If the inputs are meant to define Lvl 1 stats entirely:
        return baseAttackPower + (level - 1) * BASE_ATTACK_PER_LEVEL;
    }

    /**
     * Calculates the current effective defense of this character.
     */
    private int getDefense() {
        return baseDefense + (level - 1) * BASE_DEFENSE_PER_LEVEL;
    }

    /**
     * Computes the damage dealt by this character to a target, considering defense.
     * @return The actual damage inflicted (must be >= 0).
     */
    private int calculateDamage(RPGCharacter target) {
        if (!this.isAlive || !target.isAlive) return 0; // Safety check, though called internally with checks

        int attackerAttack = this.getAttackPower();
        int defenderDefense = target.getDefense();

        // Compute max(0, attackerPower - targetDefense)
        int damage = Math.max(0, attackerAttack - defenderDefense);
        return damage;
    }

    // --- Public API Methods ---

    /**
     * Executes an attack against another character. This is a critical, atomic encounter.
     * @param other The target character. Must not be null or self.
     * @return An EncounterResult object containing damage dealt, death information, and post-encounter snapshots.
     * @throws IllegalArgumentException if either character is null or the attack is self-directed.
     */
    public EncounterResult attack(RPGCharacter other) {
        if (this == null || other == null) {
            throw new IllegalArgumentException("Target or self cannot be null.");
        }
        if (this == other) {
            throw new IllegalArgumentException("Cannot attack self.");
        }

        // Deadlock avoidance strategy: Consistent ordering based on IDs.
        RPGCharacter self = this;
        RPGCharacter opponent = other;

        // Establish lock order: Always acquire locks in ascending order of uniqueId.
        RPGCharacter firstLocker = (self.uniqueId < opponent.uniqueId) ? self : opponent;
        RPGCharacter secondLocker = (self.uniqueId < opponent.uniqueId) ? opponent : self;

        // Acquire locks sequentially to ensure only one pair processes the encounter at a time.
        synchronized (firstLocker) {
            synchronized (secondLocker) {
                // Re-check preconditions after acquiring locks, as state might have changed externally
                if (!self.isAlive || !opponent.isAlive) {
                    // One or both are already dead; return detached no-op result.
                    return new EncounterResult(0, false, this.snapshot(), opponent.snapshot());
                }

                // 1. Compute initial state and damage potential (requires reading volatile/synchronized values)
                int incomingDamage = this.calculateDamage(opponent);

                if (incomingDamage == 0) {
                    // No damage, no state change expected from this attack regarding health/death.
                    return new EncounterResult(0, false, this.snapshot(), opponent.snapshot());
                }

                // 2. Apply damage and check for death *within* the critical section
                int originalHealth = opponent.currentHealth;
                int newHealth = Math.max(0, opponent.currentHealth - incomingDamage);

                boolean killed = (originalHealth > 0 && newHealth <= 0);
                int damageDealt = incomingDamage;

                // Commit state change for the target (opponent)
                opponent.currentHealth = newHealth;
                if (newHealth <= 0 && opponent.isAlive) {
                    opponent.isAlive = false;
                }

                // 3. Handle experience gain for the attacker (this)
                if (killed && this.isAlive) {
                    // Award XP only if the killing blow was successfully landed AND attacker is alive.
                    this.gainExperience(XP_REWARD_KILL);
                }

                // 4. Return results based on post-encounter snapshots
                return new EncounterResult(damageDealt, killed, this.snapshot(), opponent.snapshot());
            }
        }
    }

    /**
     * Restores health up to the maximum, atomically.
     * @return The resulting current health of the character after healing.
     */
    public int heal() {
        if (!this.isAlive) {
            return 0; // Dead characters remain at zero and cannot be resurrected.
        }

        synchronized (this) {
            // Atomically restore up to 10 health, capped at maxHealth.
            int oldHealth = this.currentHealth;
            int newHealth = Math.min(this.maxHealth, this.currentHealth + 10);
            if (newHealth > oldHealth) {
                this.currentHealth = newHealth;
            }
            return this.currentHealth;
        }
    }

    /**
     * Grants experience points to the character. Must be called on a living character.
     * @param amount The nonnegative XP to gain.
     * @throws IllegalStateException if the character is dead.
     */
    public void gainExperience(long amount) {
        if (!this.isAlive) {
            throw new IllegalStateException("Cannot gain experience; character is deceased.");
        }

        synchronized (this) {
            if (amount < 0) return; // Handle nonnegative constraint violation gracefully if necessary, but contract implies nonnegativity of input.

            long totalXpToAdd = amount;
            this.experience += totalXpToAdd;

            // Check for level up condition *before* applying mutation
            while (this.experience >= EXPERIENCE_PER_LEVELUP) {
                // Consume 100 points and level up
                this.experience -= EXPERIENCE_PER_LEVELUP;
                this.level++;

                // Stat changes occur upon leveling up: +2 Attack, +1 Defense
                this.baseAttackPower += BASE_ATTACK_PER_LEVEL; // Modifying base values makes subsequent attacks reflect the new baseline
                this.baseDefense += BASE_DEFENSE_PER_LEVEL;

                // Note: Health does not change during leveling.
            }
        }
    }

    /**
     * Creates a thread-safe, immutable snapshot of the character's current state.
     * @return A detached object representing the character's current status.
     */
    public RPGCharacterSnapshot snapshot() {
        synchronized (this) {
            // Read all necessary volatile/protected state variables atomically relative to each other.
            return new RPGCharacterSnapshot(
                this.name, this.uniqueId, 
                this.currentHealth, this.maxHealth, 
                this.getAttackPower(), this.getBaseDefense(), // Snapshotting current effective stats is safest for coherence
                this.level, this.experience, this.isAlive
            );
        }
    }

    // --- Immutable Data Transfer Objects (DTOs) ---

    /** Represents the result of an encounter. */
    public static class EncounterResult {
        public final int damageDealt;
        public final boolean causedDeath;
        // Snapshots taken AT THE MOMENT of encounter conclusion.
        public final RPGCharacterSnapshot attackerPostEncounter;
        public final RPGCharacterSnapshot defenderPostEncounter;

        public EncounterResult(int damageDealt, boolean causedDeath, RPGCharacterSnapshot attacker, RPGCharacterSnapshot defender) {
            this.damageDealt = damageDealt;
            this.causedDeath = causedDeath;
            this.attackerPostEncounter = attacker;
            this.defenderPostEncounter = defender;
        }
    }

    /** Represents a coherent, read-only view of the character's state at a point in time. */
    public static class RPGCharacterSnapshot {
        public final String name;
        public final long id; // Unique ID
        public final int health;
        public final int maxHealth;
        public final int attack; // Effective Attack Power at time of snapshot
        public final int defense; // Effective Defense at time of snapshot
        public final int level;
        public final long experience;
        public final boolean alive;

        public RPGCharacterSnapshot(String name, long id, int health, int maxHealth, int attack, int defense, int level, long experience, boolean alive) {
            this.name = name;
            this.id = id;
            this.health = health;
            this.maxHealth = maxHealth;
            this.attack = attack;
            this.defense = defense;
            this.level = level;
            this.experience = experience;
            this.alive = alive;
        }
    }

    // --- Required minimum method for scaling calculation consistency (used in Snapshot generation) ---
    // Note: Since the constructor inputs are used as baseAttackPower/baseDefense, we must ensure
    // that when snapshotting, we use the currently derived effective stats.
    private int getBaseDefense() {
        // For snapshotting, we must report the *current effective* defense, which includes level scaling.
        return this.getDefense(); 
    }

    // --- Testing/Verification Hooks (Optional but helpful for completeness) ---
    /* 
    // Example usage of the scaling logic verification: If constructor inputs were interpreted as Lvl 1 stats,
    // and leveling adds bonuses:
    public void simulateLevelUp(int newLevel) {
        synchronized (this) {
            if (newLevel > this.level) {
                int diff = newLevel - this.level;
                this.level = newLevel;
                // This simplified model doesn't cleanly roll back base stats if we are just forcing a level jump,
                // but in our gainExperience method, the bonuses accrue correctly on each call.
            }
        }
    }
    */
}
