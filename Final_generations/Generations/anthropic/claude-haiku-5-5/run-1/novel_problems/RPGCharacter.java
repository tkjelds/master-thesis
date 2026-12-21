@RPGCharacter.ThreadSafe
public class RPGCharacter {
    @interface ThreadSafe {}


    private static final int MAX_HEALTH = 100;
    private static final int HEAL_AMOUNT = 10;
    private static final int KILL_REWARD = 10;
    private static final int LEVEL_EXPERIENCE = 100;

    private static final Object ID_LOCK = new Object();
    private static long nextId = 1L;

    private final long id;
    private final String name;

    // Guarded by this character's monitor.
    private int health;
    private int attack;
    private int defense;
    private int level;
    private long experience;

    public RPGCharacter(String name, int health, int attack, int defense) {
        if (name == null) {
            throw new NullPointerException("name must not be null");
        }
        if (name.isEmpty()) {
            throw new IllegalArgumentException("name must not be empty");
        }
        if (health < 1 || health > MAX_HEALTH) {
            throw new IllegalArgumentException("health must be in 1..100");
        }
        if (attack < 0) {
            throw new IllegalArgumentException("attack must be nonnegative");
        }
        if (defense < 0) {
            throw new IllegalArgumentException("defense must be nonnegative");
        }
        synchronized (ID_LOCK) {
            if (nextId == Long.MAX_VALUE) {
                throw new IllegalStateException("character ID space exhausted");
            }
            this.id = nextId++;
        }
        this.name = name;
        this.health = health;
        this.attack = attack;
        this.defense = defense;
        this.level = 1;
        this.experience = 0L;
    }

    /**
     * Performs one atomic encounter in which this character attacks the other.
     * Both monitors are acquired in ascending ID order to prevent lock-order inversion.
     */
    public EncounterResult attack(RPGCharacter other) {
        if (other == null) {
            throw new NullPointerException("target must not be null");
        }
        if (other == this) {
            throw new IllegalArgumentException("self-attacks are not allowed");
        }
        RPGCharacter first = this.id < other.id ? this : other;
        RPGCharacter second = first == this ? other : this;
        synchronized (first) {
            synchronized (second) {
                return attackLocked(other);
            }
        }
    }

    // Precondition: this and other monitors are held.
    private EncounterResult attackLocked(RPGCharacter other) {
        if (health <= 0 || other.health <= 0) {
            return new EncounterResult(0, false, snapshotLocked(), other.snapshotLocked(), true);
        }

        int damage = Math.max(0, this.attack - other.defense);
        int newHealth = Math.max(0, other.health - damage);
        boolean killed = other.health > 0 && newHealth == 0;

        // Validate the killing-blow reward before any mutation.
        long[] reward = null;
        if (killed) {
            reward = planGainLocked(KILL_REWARD);
        }

        // Commit.
        other.health = newHealth;
        if (reward != null) {
            commitGainLocked(reward);
        }

        int appliedDamage = other.health == newHealth ? damage : damage;
        return new EncounterResult(appliedDamage, killed, snapshotLocked(), other.snapshotLocked(), false);
    }

    /**
     * Gains experience for a living character. Overflow is checked before mutation.
     */
    public void gainExperience(long amount) {
        if (amount < 0) {
            throw new IllegalArgumentException("experience amount must be nonnegative");
        }
        synchronized (this) {
            if (health <= 0) {
                throw new IllegalStateException("dead characters cannot gain experience");
            }
            long[] plan = planGainLocked(amount);
            commitGainLocked(plan);
        }
    }

    /**
     * Restores up to 10 health, capped at 100. A dead character stays dead at zero.
     * Returns the resulting health.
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

    public Snapshot snapshot() {
        synchronized (this) {
            return snapshotLocked();
        }
    }

    // Precondition: monitor held.
    private Snapshot snapshotLocked() {
        return new Snapshot(name, id, health, attack, defense, level, experience, health > 0);
    }

    /**
     * Computes the post-gain state {newExperience, newLevel, newAttack, newDefense}
     * without mutating anything. Throws ArithmeticException on overflow.
     * Precondition: monitor held and character alive.
     */
    private long[] planGainLocked(long amount) {
        long total = Math.addExact(experience, amount);
        long levelsGained = total / LEVEL_EXPERIENCE;
        long newExperience = total % LEVEL_EXPERIENCE;

        long newLevel = (long) level + levelsGained;
        if (newLevel > Integer.MAX_VALUE) {
            throw new ArithmeticException("level overflow");
        }
        long newAttack = (long) attack + 2L * levelsGained;
        if (newAttack > Integer.MAX_VALUE) {
            throw new ArithmeticException("attack overflow");
        }
        long newDefense = (long) defense + levelsGained;
        if (newDefense > Integer.MAX_VALUE) {
            throw new ArithmeticException("defense overflow");
        }
        return new long[] { newExperience, newLevel, newAttack, newDefense };
    }

    // Precondition: monitor held; plan came from planGainLocked under the same monitor.
    private void commitGainLocked(long[] plan) {
        experience = plan[0];
        level = (int) plan[1];
        attack = (int) plan[2];
        defense = (int) plan[3];
    }

    public static final class Snapshot {
        private final String name;
        private final long id;
        private final int health;
        private final int attack;
        private final int defense;
        private final int level;
        private final long experience;
        private final boolean alive;

        Snapshot(String name, long id, int health, int attack, int defense,
                 int level, long experience, boolean alive) {
            this.name = name;
            this.id = id;
            this.health = health;
            this.attack = attack;
            this.defense = defense;
            this.level = level;
            this.experience = experience;
            this.alive = alive;
        }

        public String getName() { return name; }
        public long getId() { return id; }
        public int getHealth() { return health; }
        public int getAttack() { return attack; }
        public int getDefense() { return defense; }
        public int getLevel() { return level; }
        public long getExperience() { return experience; }
        public boolean isAlive() { return alive; }
    }

    public static final class EncounterResult {
        private final int damageApplied;
        private final boolean targetKilled;
        private final Snapshot attackerSnapshot;
        private final Snapshot targetSnapshot;
        private final boolean noOp;

        EncounterResult(int damageApplied, boolean targetKilled,
                        Snapshot attackerSnapshot, Snapshot targetSnapshot, boolean noOp) {
            this.damageApplied = damageApplied;
            this.targetKilled = targetKilled;
            this.attackerSnapshot = attackerSnapshot;
            this.targetSnapshot = targetSnapshot;
            this.noOp = noOp;
        }

        public int getDamageApplied() { return damageApplied; }
        public boolean isTargetKilled() { return targetKilled; }
        public Snapshot getAttackerSnapshot() { return attackerSnapshot; }
        public Snapshot getTargetSnapshot() { return targetSnapshot; }
        public boolean isNoOp() { return noOp; }
    }
}
