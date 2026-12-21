@RPGCharacter.ThreadSafe
public final class RPGCharacter {
    @interface ThreadSafe {}

    public static final int MAX_HEALTH = 100;

    private static long nextId = 1L;
    private static boolean idsExhausted;

    private final String name;
    private final long id;
    private int health;
    private int attackPower;
    private int defense;
    private long level;
    private long experience;

    public RPGCharacter(String name, int health, int attackPower, int defense) {
        if (name == null) {
            throw new NullPointerException("name");
        }
        if (name.length() == 0) {
            throw new IllegalArgumentException("name must be nonempty");
        }
        if (health < 1 || health > MAX_HEALTH) {
            throw new IllegalArgumentException("health must be in 1..100");
        }
        if (attackPower < 0 || defense < 0) {
            throw new IllegalArgumentException("attack power and defense must be nonnegative");
        }

        this.name = name;
        this.id = allocateId();
        this.health = health;
        this.attackPower = attackPower;
        this.defense = defense;
        this.level = 1L;
        this.experience = 0L;
    }

    private static long allocateId() {
        synchronized (RPGCharacter.class) {
            if (idsExhausted) {
                throw new IllegalStateException("character IDs exhausted");
            }

            long id = nextId;
            if (id == Long.MAX_VALUE) {
                idsExhausted = true;
            } else {
                nextId = id + 1L;
            }
            return id;
        }
    }

    public EncounterResult attack(RPGCharacter other) {
        if (other == null) {
            throw new NullPointerException("other");
        }
        if (other == this) {
            throw new IllegalArgumentException("a character cannot attack itself");
        }

        if (id < other.id) {
            synchronized (this) {
                synchronized (other) {
                    return encounterLocked(other);
                }
            }
        } else {
            synchronized (other) {
                synchronized (this) {
                    return encounterLocked(other);
                }
            }
        }
    }

    private EncounterResult encounterLocked(RPGCharacter other) {
        if (health == 0 || other.health == 0) {
            return new EncounterResult(
                    0, false, snapshotLocked(), other.snapshotLocked());
        }

        int potentialDamage = attackPower > other.defense
                ? attackPower - other.defense
                : 0;
        int damage = potentialDamage < other.health ? potentialDamage : other.health;
        boolean causedDeath = damage > 0 && damage == other.health;

        ExperiencePlan rewardPlan = causedDeath ? planExperience(10L) : null;

        if (causedDeath) {
            applyExperiencePlan(rewardPlan);
        }
        other.health -= damage;

        return new EncounterResult(
                damage, causedDeath, snapshotLocked(), other.snapshotLocked());
    }

    public int heal() {
        synchronized (this) {
            if (health == 0) {
                return 0;
            }
            int restored = health + 10;
            health = restored > MAX_HEALTH ? MAX_HEALTH : restored;
            return health;
        }
    }

    public void gainExperience(long amount) {
        if (amount < 0L) {
            throw new IllegalArgumentException("amount must be nonnegative");
        }

        synchronized (this) {
            if (health == 0) {
                throw new IllegalStateException("a dead character cannot gain experience");
            }
            applyExperiencePlan(planExperience(amount));
        }
    }

    private ExperiencePlan planExperience(long amount) {
        long remainderTotal = experience + amount % 100L;
        long levelsGained = amount / 100L + remainderTotal / 100L;
        long newExperience = remainderTotal % 100L;

        if (levelsGained > Long.MAX_VALUE - level) {
            throw new ArithmeticException("level overflow");
        }
        if (levelsGained > (Integer.MAX_VALUE - (long) attackPower) / 2L) {
            throw new ArithmeticException("attack power overflow");
        }
        if (levelsGained > Integer.MAX_VALUE - (long) defense) {
            throw new ArithmeticException("defense overflow");
        }

        return new ExperiencePlan(
                level + levelsGained,
                newExperience,
                attackPower + (int) (levelsGained * 2L),
                defense + (int) levelsGained);
    }

    private void applyExperiencePlan(ExperiencePlan plan) {
        level = plan.level;
        experience = plan.experience;
        attackPower = plan.attackPower;
        defense = plan.defense;
    }

    public Snapshot snapshot() {
        synchronized (this) {
            return snapshotLocked();
        }
    }

    private Snapshot snapshotLocked() {
        return new Snapshot(name, id, health, attackPower, defense, level,
                experience, health > 0);
    }

    private static final class ExperiencePlan {
        private final long level;
        private final long experience;
        private final int attackPower;
        private final int defense;

        private ExperiencePlan(long level, long experience, int attackPower, int defense) {
            this.level = level;
            this.experience = experience;
            this.attackPower = attackPower;
            this.defense = defense;
        }
    }

    public static final class Snapshot {
        public final String name;
        public final long id;
        public final int health;
        public final int attackPower;
        public final int defense;
        public final long level;
        public final long experience;
        public final boolean alive;

        private Snapshot(String name, long id, int health, int attackPower,
                         int defense, long level, long experience, boolean alive) {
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

        public long getLevel() {
            return level;
        }

        public long getExperience() {
            return experience;
        }

        public boolean isAlive() {
            return alive;
        }
    }

    public static final class EncounterResult {
        public final int damage;
        public final boolean causedDeath;
        public final Snapshot attackerSnapshot;
        public final Snapshot targetSnapshot;

        private EncounterResult(int damage, boolean causedDeath,
                                Snapshot attackerSnapshot, Snapshot targetSnapshot) {
            this.damage = damage;
            this.causedDeath = causedDeath;
            this.attackerSnapshot = attackerSnapshot;
            this.targetSnapshot = targetSnapshot;
        }

        public int getDamage() {
            return damage;
        }

        public boolean causedDeath() {
            return causedDeath;
        }

        public boolean isDeathCaused() {
            return causedDeath;
        }

        public Snapshot getAttackerSnapshot() {
            return attackerSnapshot;
        }

        public Snapshot getTargetSnapshot() {
            return targetSnapshot;
        }
    }
}
