import java.util.Objects;

@RPGCharacter.ThreadSafe
public class RPGCharacter {
    @interface ThreadSafe {}

    private static final int MAX_HEALTH = 100;
    private static final int HEAL_AMOUNT = 10;
    private static final long KILL_REWARD = 10L;
    private static final long XP_PER_LEVEL = 100L;

    private static final Object ID_LOCK = new Object();
    private static long nextId = 1L;

    private final String name;
    private final long id;

    // Guarded by this character's monitor
    private int health;
    private int attackPower;
    private int defense;
    private int level;
    private long experience;

    public static final class Snapshot {
        private final String name;
        private final long id;
        private final int health;
        private final int attackPower;
        private final int defense;
        private final int level;
        private final long experience;
        private final boolean alive;

        private Snapshot(String name, long id, int health, int attackPower, int defense,
                         int level, long experience) {
            this.name = name;
            this.id = id;
            this.health = health;
            this.attackPower = attackPower;
            this.defense = defense;
            this.level = level;
            this.experience = experience;
            this.alive = health > 0;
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
            return "Snapshot{name=" + name + ", id=" + id + ", health=" + health
                    + ", attack=" + attackPower + ", defense=" + defense
                    + ", level=" + level + ", xp=" + experience + ", alive=" + alive + "}";
        }
    }

    public static final class AttackResult {
        private final boolean applied;
        private final int damage;
        private final boolean causedDeath;
        private final Snapshot attacker;
        private final Snapshot target;

        private AttackResult(boolean applied, int damage, boolean causedDeath,
                             Snapshot attacker, Snapshot target) {
            this.applied = applied;
            this.damage = damage;
            this.causedDeath = causedDeath;
            this.attacker = attacker;
            this.target = target;
        }

        public boolean isApplied() { return applied; }
        public int getDamage() { return damage; }
        public boolean causedDeath() { return causedDeath; }
        public boolean isCausedDeath() { return causedDeath; }
        public Snapshot getAttackerSnapshot() { return attacker; }
        public Snapshot getTargetSnapshot() { return target; }

        @Override
        public String toString() {
            return "AttackResult{applied=" + applied + ", damage=" + damage
                    + ", causedDeath=" + causedDeath + ", attacker=" + attacker
                    + ", target=" + target + "}";
        }
    }

    public RPGCharacter(String name, int health, int attackPower, int defense) {
        Objects.requireNonNull(name, "name");
        if (name.isEmpty()) {
            throw new IllegalArgumentException("name must not be empty");
        }
        if (health < 1 || health > MAX_HEALTH) {
            throw new IllegalArgumentException("health must be in 1..100");
        }
        if (attackPower < 0) {
            throw new IllegalArgumentException("attackPower must be nonnegative");
        }
        if (defense < 0) {
            throw new IllegalArgumentException("defense must be nonnegative");
        }
        this.name = name;
        this.health = health;
        this.attackPower = attackPower;
        this.defense = defense;
        this.level = 1;
        this.experience = 0L;
        synchronized (ID_LOCK) {
            if (nextId == Long.MAX_VALUE) {
                throw new IllegalStateException("character IDs exhausted");
            }
            this.id = nextId++;
        }
    }

    // Must be called while holding this monitor.
    private Snapshot snapshotLocked() {
        return new Snapshot(name, id, health, attackPower, defense, level, experience);
    }

    public Snapshot snapshot() {
        synchronized (this) {
            return snapshotLocked();
        }
    }

    public int heal() {
        synchronized (this) {
            if (health == 0) {
                return 0;
            }
            health = Math.min(MAX_HEALTH, health + HEAL_AMOUNT);
            return health;
        }
    }

    // Computed progression; null-free holder for validated results.
    private static final class Progress {
        final long newExperience;
        final int newLevel;
        final int newAttack;
        final int newDefense;

        Progress(long e, int l, int a, int d) {
            newExperience = e;
            newLevel = l;
            newAttack = a;
            newDefense = d;
        }
    }

    // Must hold this monitor. Throws ArithmeticException on overflow without mutating.
    private Progress computeGain(long amount) {
        if (amount > Long.MAX_VALUE - experience) {
            throw new ArithmeticException("experience overflow");
        }
        long total = experience + amount;
        long levels = total / XP_PER_LEVEL;
        long remainder = total % XP_PER_LEVEL;
        long newLevel = (long) level + levels;
        if (newLevel > Integer.MAX_VALUE) {
            throw new ArithmeticException("level overflow");
        }
        // levels <= Long.MAX_VALUE/100, so 2*levels does not overflow long
        long newAttack = (long) attackPower + 2L * levels;
        if (newAttack > Integer.MAX_VALUE || newAttack < 0) {
            throw new ArithmeticException("attack overflow");
        }
        long newDefense = (long) defense + levels;
        if (newDefense > Integer.MAX_VALUE || newDefense < 0) {
            throw new ArithmeticException("defense overflow");
        }
        return new Progress(remainder, (int) newLevel, (int) newAttack, (int) newDefense);
    }

    private void apply(Progress p) {
        experience = p.newExperience;
        level = p.newLevel;
        attackPower = p.newAttack;
        defense = p.newDefense;
    }

    public void gainExperience(long amount) {
        if (amount < 0) {
            throw new IllegalArgumentException("amount must be nonnegative");
        }
        synchronized (this) {
            if (health == 0) {
                throw new IllegalStateException("character is dead");
            }
            Progress p = computeGain(amount);
            apply(p);
        }
    }

    public AttackResult attack(RPGCharacter other) {
        Objects.requireNonNull(other, "other");
        if (other == this) {
            throw new IllegalArgumentException("cannot attack self");
        }
        RPGCharacter first = this.id < other.id ? this : other;
        RPGCharacter second = first == this ? other : this;
        synchronized (first) {
            synchronized (second) {
                if (this.health == 0 || other.health == 0) {
                    return new AttackResult(false, 0, false,
                            this.snapshotLocked(), other.snapshotLocked());
                }
                int raw = Math.max(0, this.attackPower - other.defense);
                int applied = Math.min(raw, other.health);
                boolean dies = applied > 0 && applied == other.health;
                Progress reward = null;
                if (dies) {
                    // validate before any mutation
                    reward = this.computeGain(KILL_REWARD);
                }
                other.health -= applied;
                if (dies) {
                    this.apply(reward);
                }
                return new AttackResult(true, applied, dies,
                        this.snapshotLocked(), other.snapshotLocked());
            }
        }
    }
}
