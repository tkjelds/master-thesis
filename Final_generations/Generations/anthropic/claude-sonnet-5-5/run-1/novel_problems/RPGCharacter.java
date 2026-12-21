@RPGCharacter.ThreadSafe
public class RPGCharacter {
    @interface ThreadSafe {}

    public static final int MAX_HEALTH = 100;
    private static final int KILL_REWARD = 10;
    private static final int HEAL_AMOUNT = 10;

    private static final Object ID_LOCK = new Object();
    private static long nextId = 1;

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
        private final int attack;
        private final int defense;
        private final int level;
        private final long experience;
        private final boolean alive;

        private Snapshot(String name, long id, int health, int attack, int defense,
                         int level, long experience) {
            this.name = name;
            this.id = id;
            this.health = health;
            this.attack = attack;
            this.defense = defense;
            this.level = level;
            this.experience = experience;
            this.alive = health > 0;
        }

        public String getName() { return name; }
        public long getId() { return id; }
        public int getHealth() { return health; }
        public int getAttack() { return attack; }
        public int getDefense() { return defense; }
        public int getLevel() { return level; }
        public long getExperience() { return experience; }
        public boolean isAlive() { return alive; }

        @Override
        public String toString() {
            return "Snapshot{name=" + name + ", id=" + id + ", health=" + health
                    + ", attack=" + attack + ", defense=" + defense + ", level=" + level
                    + ", experience=" + experience + ", alive=" + alive + "}";
        }
    }

    public static final class EncounterResult {
        private final int damage;
        private final boolean causedDeath;
        private final Snapshot attacker;
        private final Snapshot target;

        private EncounterResult(int damage, boolean causedDeath, Snapshot attacker, Snapshot target) {
            this.damage = damage;
            this.causedDeath = causedDeath;
            this.attacker = attacker;
            this.target = target;
        }

        public int getDamage() { return damage; }
        public boolean causedDeath() { return causedDeath; }
        public Snapshot getAttackerSnapshot() { return attacker; }
        public Snapshot getTargetSnapshot() { return target; }

        @Override
        public String toString() {
            return "EncounterResult{damage=" + damage + ", causedDeath=" + causedDeath
                    + ", attacker=" + attacker + ", target=" + target + "}";
        }
    }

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
        if (attackPower < 0 || defense < 0) {
            throw new IllegalArgumentException("attack and defense must be nonnegative");
        }
        this.name = name;
        this.health = health;
        this.attackPower = attackPower;
        this.defense = defense;
        this.level = 1;
        this.experience = 0;
        synchronized (ID_LOCK) {
            if (nextId == Long.MAX_VALUE) {
                throw new IllegalStateException("character IDs exhausted");
            }
            this.id = nextId++;
        }
    }

    private Snapshot snapshotLocked() {
        return new Snapshot(name, id, health, attackPower, defense, level, experience);
    }

    public Snapshot snapshot() {
        synchronized (this) {
            return snapshotLocked();
        }
    }

    public String getName() { return name; }
    public long getId() { return id; }

    /**
     * Computes new {level, experience, attack, defense} after adding amount.
     * Throws ArithmeticException on any overflow; performs no mutation.
     * Must be called with the monitor held.
     */
    private long[] computeProgress(long amount) {
        if (amount > Long.MAX_VALUE - experience) {
            throw new ArithmeticException("experience overflow");
        }
        long total = experience + amount;
        long gained = total / 100;
        long rem = total % 100;
        long newLevel = (long) level + gained;
        long newAttack = (long) attackPower + 2L * gained;
        long newDefense = (long) defense + gained;
        if (newLevel > Integer.MAX_VALUE || newAttack > Integer.MAX_VALUE
                || newDefense > Integer.MAX_VALUE) {
            throw new ArithmeticException("level or stat overflow");
        }
        return new long[] {newLevel, rem, newAttack, newDefense};
    }

    private void applyProgress(long[] p) {
        level = (int) p[0];
        experience = p[1];
        attackPower = (int) p[2];
        defense = (int) p[3];
    }

    public void gainExperience(long amount) {
        if (amount < 0) {
            throw new IllegalArgumentException("amount must be nonnegative");
        }
        synchronized (this) {
            if (health <= 0) {
                throw new IllegalStateException("character is dead");
            }
            long[] p = computeProgress(amount);
            applyProgress(p);
        }
    }

    public int heal() {
        synchronized (this) {
            if (health <= 0) {
                return 0;
            }
            health = Math.min(MAX_HEALTH, health + HEAL_AMOUNT);
            return health;
        }
    }

    public EncounterResult attack(RPGCharacter other) {
        if (other == null) {
            throw new NullPointerException("other");
        }
        if (other == this) {
            throw new IllegalArgumentException("cannot attack self");
        }
        RPGCharacter first;
        RPGCharacter second;
        if (this.id < other.id) {
            first = this;
            second = other;
        } else {
            first = other;
            second = this;
        }
        synchronized (first) {
            synchronized (second) {
                if (this.health <= 0 || other.health <= 0) {
                    return new EncounterResult(0, false, this.snapshotLocked(), other.snapshotLocked());
                }
                int dmg = Math.max(0, this.attackPower - other.defense);
                int newHealth = Math.max(0, other.health - dmg);
                boolean kills = other.health > 0 && newHealth == 0;
                int applied = other.health - newHealth;
                long[] progress = null;
                if (kills) {
                    // Validate reward before any mutation
                    progress = this.computeProgress(KILL_REWARD);
                }
                other.health = newHealth;
                if (kills) {
                    this.applyProgress(progress);
                }
                return new EncounterResult(applied, kills, this.snapshotLocked(), other.snapshotLocked());
            }
        }
    }
}
