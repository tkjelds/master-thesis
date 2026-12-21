import java.io.Serializable;

@RPGCharacter.ThreadSafe
public class RPGCharacter {
    @interface ThreadSafe {}

    private static final Object ID_LOCK = new Object();
    private static long nextId = 1L;

    private static final int MAX_HEALTH = 100;
    private static final int HEAL_AMOUNT = 10;
    private static final long KILL_REWARD = 10L;
    private static final long XP_PER_LEVEL = 100L;

    private final long id;
    private final String name;

    // Guarded by this character's monitor
    private int health;
    private int attackPower;
    private int defense;
    private int level;
    private long experience;

    public static final class Snapshot implements Serializable {
        private static final long serialVersionUID = 1L;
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
                    + ", level=" + level + ", exp=" + experience + ", alive=" + alive + "}";
        }
    }

    public static final class AttackResult implements Serializable {
        private static final long serialVersionUID = 1L;
        private final int damageApplied;
        private final boolean causedDeath;
        private final Snapshot attacker;
        private final Snapshot target;

        private AttackResult(int damageApplied, boolean causedDeath, Snapshot attacker, Snapshot target) {
            this.damageApplied = damageApplied;
            this.causedDeath = causedDeath;
            this.attacker = attacker;
            this.target = target;
        }

        public int getDamageApplied() { return damageApplied; }
        public boolean causedDeath() { return causedDeath; }
        public Snapshot getAttacker() { return attacker; }
        public Snapshot getTarget() { return target; }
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
        this.experience = 0L;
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

    public AttackResult attack(RPGCharacter other) {
        if (other == null) {
            throw new NullPointerException("other");
        }
        if (other == this) {
            throw new IllegalArgumentException("self-attack not allowed");
        }
        RPGCharacter first = this.id < other.id ? this : other;
        RPGCharacter second = first == this ? other : this;
        synchronized (first) {
            synchronized (second) {
                return attackLocked(other);
            }
        }
    }

    // Both monitors held.
    private AttackResult attackLocked(RPGCharacter target) {
        if (this.health <= 0 || target.health <= 0) {
            return new AttackResult(0, false, this.snapshotLocked(), target.snapshotLocked());
        }
        long rawDamage = Math.max(0L, (long) this.attackPower - (long) target.defense);
        int newTargetHealth = (int) Math.max(0L, (long) target.health - rawDamage);
        int applied = target.health - newTargetHealth;
        boolean kills = newTargetHealth == 0;

        long[] plan = null;
        if (kills) {
            // validate everything before any mutation
            plan = this.planExperience(KILL_REWARD);
        }
        target.health = newTargetHealth;
        if (kills) {
            this.commitPlan(plan);
        }
        return new AttackResult(applied, kills, this.snapshotLocked(), target.snapshotLocked());
    }

    // Caller holds monitor. Returns {newExp, newLevel, newAttack, newDefense}; throws without mutating.
    private long[] planExperience(long amount) {
        if (amount > Long.MAX_VALUE - experience) {
            throw new ArithmeticException("experience overflow");
        }
        long total = experience + amount;
        long gained = total / XP_PER_LEVEL;
        long rem = total % XP_PER_LEVEL;
        if (gained > (long) Integer.MAX_VALUE - level) {
            throw new ArithmeticException("level overflow");
        }
        long newLevel = level + gained;
        long newAttack = (long) attackPower + 2L * gained;
        long newDefense = (long) defense + gained;
        if (newAttack > Integer.MAX_VALUE || newDefense > Integer.MAX_VALUE) {
            throw new ArithmeticException("stat overflow");
        }
        return new long[] { rem, newLevel, newAttack, newDefense };
    }

    private void commitPlan(long[] plan) {
        experience = plan[0];
        level = (int) plan[1];
        attackPower = (int) plan[2];
        defense = (int) plan[3];
    }

    public void gainExperience(long amount) {
        if (amount < 0) {
            throw new IllegalArgumentException("amount must be nonnegative");
        }
        synchronized (this) {
            if (health <= 0) {
                throw new IllegalStateException("character is dead");
            }
            long[] plan = planExperience(amount);
            commitPlan(plan);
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
}
