@RPGCharacter.ThreadSafe
public class RPGCharacter {
    @interface ThreadSafe {}


    private static final Object ID_LOCK = new Object();
    private static long nextId = 1L;

    private static final int MAX_HEALTH = 100;
    private static final int HEAL_AMOUNT = 10;
    private static final long KILL_EXPERIENCE = 10L;
    private static final long POINTS_PER_LEVEL = 100L;
    private static final int ATTACK_PER_LEVEL = 2;
    private static final int DEFENSE_PER_LEVEL = 1;

    private final String name;
    private final long id;

    // All mutable fields below are guarded by this character's monitor.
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
        if (attack < 0 || defense < 0) {
            throw new IllegalArgumentException("attack and defense must be nonnegative");
        }
        this.name = name;
        this.health = health;
        this.attack = attack;
        this.defense = defense;
        this.level = 1;
        this.experience = 0L;
        this.id = allocateId();
    }

    private static long allocateId() {
        synchronized (ID_LOCK) {
            if (nextId == Long.MAX_VALUE) {
                throw new IllegalStateException("character ID space exhausted");
            }
            long allocated = nextId;
            nextId++;
            return allocated;
        }
    }

    /**
     * Performs one atomic two-character encounter. Locks are acquired in ascending
     * ID order to avoid lock-order inversion.
     */
    public AttackResult attack(RPGCharacter other) {
        if (other == null) {
            throw new NullPointerException("target must not be null");
        }
        if (other == this) {
            throw new IllegalArgumentException("self-attacks are not allowed");
        }
        RPGCharacter first = this.id < other.id ? this : other;
        RPGCharacter second = (first == this) ? other : this;
        synchronized (first) {
            synchronized (second) {
                return encounter(other);
            }
        }
    }

    // Caller must hold the monitors of both this (attacker) and target.
    private AttackResult encounter(RPGCharacter target) {
        if (this.health == 0 || target.health == 0) {
            return new AttackResult(0, false, snapshotLocked(), target.snapshotLocked());
        }

        int raw = this.attack - target.defense;
        int damage = Math.max(0, raw);
        int before = target.health;
        int applied = Math.min(damage, before);
        boolean killed = damage >= before;

        // Compute the killing-blow reward first so that any overflow failure
        // occurs before any mutation is committed.
        Progress reward = null;
        if (killed) {
            reward = planExperience(KILL_EXPERIENCE);
        }

        target.health = before - applied;
        if (reward != null) {
            applyProgress(reward);
        }

        return new AttackResult(applied, killed, snapshotLocked(), target.snapshotLocked());
    }

    /** Restores up to 10 health, capped at 100. Dead characters stay dead and return 0. */
    public int heal() {
        synchronized (this) {
            if (health == 0) {
                return 0;
            }
            health = Math.min(MAX_HEALTH, health + HEAL_AMOUNT);
            return health;
        }
    }

    /** Grants nonnegative experience to a living character. */
    public void gainExperience(long amount) {
        if (amount < 0) {
            throw new IllegalArgumentException("experience amount must be nonnegative");
        }
        synchronized (this) {
            if (health == 0) {
                throw new IllegalStateException("dead characters cannot gain experience");
            }
            Progress p = planExperience(amount);
            applyProgress(p);
        }
    }

    /** Returns a detached, coherent snapshot of this character's state. */
    public Snapshot snapshot() {
        synchronized (this) {
            return snapshotLocked();
        }
    }

    // Caller must hold this character's monitor.
    private Snapshot snapshotLocked() {
        return new Snapshot(name, id, health, attack, defense, level, experience, health > 0);
    }

    // Caller must hold this character's monitor. Performs all overflow checks
    // without mutating any state.
    private Progress planExperience(long amount) {
        long total = Math.addExact(experience, amount);
        long levelsGained = total / POINTS_PER_LEVEL;
        long newExperience = total % POINTS_PER_LEVEL;

        long newLevel = (long) level + levelsGained;
        if (newLevel > Integer.MAX_VALUE) {
            throw new ArithmeticException("level overflow");
        }
        long newAttack = (long) attack + (long) ATTACK_PER_LEVEL * levelsGained;
        if (newAttack > Integer.MAX_VALUE) {
            throw new ArithmeticException("attack overflow");
        }
        long newDefense = (long) defense + (long) DEFENSE_PER_LEVEL * levelsGained;
        if (newDefense > Integer.MAX_VALUE) {
            throw new ArithmeticException("defense overflow");
        }
        return new Progress((int) newLevel, (int) newAttack, (int) newDefense, newExperience);
    }

    // Caller must hold this character's monitor.
    private void applyProgress(Progress p) {
        this.level = p.level;
        this.attack = p.attack;
        this.defense = p.defense;
        this.experience = p.experience;
    }

    private static final class Progress {
        final int level;
        final int attack;
        final int defense;
        final long experience;

        Progress(int level, int attack, int defense, long experience) {
            this.level = level;
            this.attack = attack;
            this.defense = defense;
            this.experience = experience;
        }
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

    public static final class AttackResult {
        private final int appliedDamage;
        private final boolean targetDefeated;
        private final Snapshot attacker;
        private final Snapshot target;

        AttackResult(int appliedDamage, boolean targetDefeated, Snapshot attacker, Snapshot target) {
            this.appliedDamage = appliedDamage;
            this.targetDefeated = targetDefeated;
            this.attacker = attacker;
            this.target = target;
        }

        public int getAppliedDamage() { return appliedDamage; }
        public boolean didTargetDie() { return targetDefeated; }
        public Snapshot getAttacker() { return attacker; }
        public Snapshot getTarget() { return target; }
    }
}
