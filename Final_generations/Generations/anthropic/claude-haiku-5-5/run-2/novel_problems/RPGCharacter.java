@RPGCharacter.ThreadSafe
public class RPGCharacter {
    @interface ThreadSafe {}


    public static final int MAX_HEALTH = 100;
    public static final int HEAL_AMOUNT = 10;
    public static final long KILL_REWARD_EXPERIENCE = 10L;

    private static final long POINTS_PER_LEVEL = 100L;
    private static final long ATTACK_PER_LEVEL = 2L;
    private static final long DEFENSE_PER_LEVEL = 1L;

    private static final Object ID_LOCK = new Object();
    private static long nextId = 1L;

    private final String name;
    private final long id;

    // Guarded by this character's intrinsic monitor.
    private int health;
    private int attackPower;
    private int defense;
    private int level;
    private long experience; // always in 0..99 after conversion to levels

    public RPGCharacter(String name, int health, int attackPower, int defense) {
        if (name == null) {
            throw new NullPointerException("name");
        }
        if (name.isEmpty()) {
            throw new IllegalArgumentException("name must be nonempty");
        }
        if (health < 1 || health > MAX_HEALTH) {
            throw new IllegalArgumentException("health must be in 1..100");
        }
        if (attackPower < 0) {
            throw new IllegalArgumentException("attack power must be nonnegative");
        }
        if (defense < 0) {
            throw new IllegalArgumentException("defense must be nonnegative");
        }
        this.name = name;
        this.id = allocateId();
        this.health = health;
        this.attackPower = attackPower;
        this.defense = defense;
        this.level = 1;
        this.experience = 0L;
    }

    private static long allocateId() {
        synchronized (ID_LOCK) {
            if (nextId == Long.MAX_VALUE) {
                throw new IllegalStateException("character ID space exhausted");
            }
            return nextId++;
        }
    }

    /**
     * Performs one atomic two-character encounter. Locks are acquired in
     * ascending ID order, so reciprocal attacks cannot deadlock.
     */
    public EncounterResult attack(RPGCharacter target) {
        if (target == null) {
            throw new NullPointerException("target");
        }
        if (target == this) {
            throw new IllegalArgumentException("self-attacks are not allowed");
        }
        RPGCharacter first = this.id < target.id ? this : target;
        RPGCharacter second = (first == this) ? target : this;
        synchronized (first) {
            synchronized (second) {
                return resolveEncounter(target);
            }
        }
    }

    // Caller must hold the monitors of both this and target.
    private EncounterResult resolveEncounter(RPGCharacter target) {
        if (this.health <= 0 || target.health <= 0) {
            return new EncounterResult(0, false, false,
                    snapshotLocked(), target.snapshotLocked());
        }

        long raw = Math.max(0L, (long) this.attackPower - (long) target.defense);
        int applied = (int) Math.min(raw, (long) target.health);
        boolean killed = (target.health - applied) == 0;

        // Validate the killing-blow reward before any mutation so that
        // failure cannot leave damage committed without its reward.
        if (killed) {
            this.validateAward(KILL_REWARD_EXPERIENCE);
        }

        target.health -= applied;

        if (killed) {
            this.applyAward(KILL_REWARD_EXPERIENCE);
        }

        return new EncounterResult(applied, killed, true,
                snapshotLocked(), target.snapshotLocked());
    }

    /**
     * Atomically restores up to HEAL_AMOUNT health, capped at MAX_HEALTH.
     * Dead characters remain at zero. Returns resulting health.
     */
    public int heal() {
        synchronized (this) {
            if (health <= 0) {
                return 0;
            }
            health = Math.min(MAX_HEALTH, health + HEAL_AMOUNT);
            return health;
        }
    }

    /**
     * Grants nonnegative experience to a living character.
     */
    public void gainExperience(long amount) {
        if (amount < 0L) {
            throw new IllegalArgumentException("experience amount must be nonnegative");
        }
        synchronized (this) {
            if (health <= 0) {
                throw new IllegalStateException("dead characters cannot gain experience");
            }
            validateAward(amount);
            applyAward(amount);
        }
    }

    /**
     * Checks that awarding amount experience will not overflow level, attack
     * or defense. Does not mutate state. Caller must hold this monitor.
     */
    private void validateAward(long amount) {
        long levelsGained = levelsGainedFor(amount);
        if ((long) level + levelsGained > Integer.MAX_VALUE) {
            throw new IllegalStateException("level overflow");
        }
        if ((long) attackPower + ATTACK_PER_LEVEL * levelsGained > Integer.MAX_VALUE) {
            throw new IllegalStateException("attack power overflow");
        }
        if ((long) defense + DEFENSE_PER_LEVEL * levelsGained > Integer.MAX_VALUE) {
            throw new IllegalStateException("defense overflow");
        }
    }

    /**
     * Applies a previously validated award. Caller must hold this monitor.
     */
    private void applyAward(long amount) {
        long total = experience + (amount % POINTS_PER_LEVEL);
        long levelsGained = (amount / POINTS_PER_LEVEL) + (total / POINTS_PER_LEVEL);
        experience = total % POINTS_PER_LEVEL;
        level = (int) (level + levelsGained);
        attackPower = (int) (attackPower + ATTACK_PER_LEVEL * levelsGained);
        defense = (int) (defense + DEFENSE_PER_LEVEL * levelsGained);
    }

    // Overflow-free computation of number of levels gained by amount.
    private long levelsGainedFor(long amount) {
        long total = experience + (amount % POINTS_PER_LEVEL); // < 200
        return (amount / POINTS_PER_LEVEL) + (total / POINTS_PER_LEVEL);
    }

    /**
     * Returns a coherent, detached snapshot of this character.
     */
    public Snapshot snapshot() {
        synchronized (this) {
            return snapshotLocked();
        }
    }

    // Caller must hold this monitor.
    private Snapshot snapshotLocked() {
        return new Snapshot(name, id, health, attackPower, defense,
                level, experience, health > 0);
    }

    public String getName() {
        return name;
    }

    public long getId() {
        return id;
    }

    /**
     * Immutable, detached view of a character's state.
     */
    public static final class Snapshot {
        private final String name;
        private final long id;
        private final int health;
        private final int attackPower;
        private final int defense;
        private final int level;
        private final long experience;
        private final boolean alive;

        Snapshot(String name, long id, int health, int attackPower, int defense,
                 int level, long experience, boolean alive) {
            this.name = name;
            this.id = id;
            this.health = health;
            this.attackPower = attackPower;
            this.defense = defense;
            this.level = level;
            this.experience = experience;
            this.alive = alive;
        }

        public String getName() {
            return name;
        }

        public long getId() {
            return id;
        }

        public int getHealth() {
            return health;
        }

        public int getAttackPower() {
            return attackPower;
        }

        public int getDefense() {
            return defense;
        }

        public int getLevel() {
            return level;
        }

        public long getExperience() {
            return experience;
        }

        public boolean isAlive() {
            return alive;
        }
    }

    /**
     * Immutable, detached result of one encounter.
     */
    public static final class EncounterResult {
        private final int appliedDamage;
        private final boolean causedDeath;
        private final boolean performed;
        private final Snapshot attacker;
        private final Snapshot target;

        EncounterResult(int appliedDamage, boolean causedDeath, boolean performed,
                        Snapshot attacker, Snapshot target) {
            this.appliedDamage = appliedDamage;
            this.causedDeath = causedDeath;
            this.performed = performed;
            this.attacker = attacker;
            this.target = target;
        }

        public int getAppliedDamage() {
            return appliedDamage;
        }

        public boolean causedDeath() {
            return causedDeath;
        }

        /** False if the encounter was a no-op because a party was already dead. */
        public boolean wasPerformed() {
            return performed;
        }

        public Snapshot getAttacker() {
            return attacker;
        }

        public Snapshot getTarget() {
            return target;
        }
    }
}
