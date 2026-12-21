@RPGCharacter.ThreadSafe
public final class RPGCharacter {
    @interface ThreadSafe {}

    private static final Object ID_LOCK = new Object();
    private static long nextId = 1L;
    private static boolean idsExhausted;

    private final long id;
    private final String name;

    private int health;
    private int attackPower;
    private int defense;
    private int level;
    private long experience;

    public RPGCharacter(String name, int health, int attackPower, int defense) {
        if (name == null || name.length() == 0) {
            throw new IllegalArgumentException("name must be nonempty");
        }
        if (health < 1 || health > 100) {
            throw new IllegalArgumentException("health must be in 1..100");
        }
        if (attackPower < 0) {
            throw new IllegalArgumentException("attack power must be nonnegative");
        }
        if (defense < 0) {
            throw new IllegalArgumentException("defense must be nonnegative");
        }

        this.id = allocateId();
        this.name = name;
        this.health = health;
        this.attackPower = attackPower;
        this.defense = defense;
        this.level = 1;
        this.experience = 0L;
    }

    private static long allocateId() {
        synchronized (ID_LOCK) {
            if (idsExhausted) {
                throw new IllegalStateException("character ID space exhausted");
            }

            long allocated = nextId;
            if (allocated == Long.MAX_VALUE) {
                idsExhausted = true;
            } else {
                nextId = allocated + 1L;
            }
            return allocated;
        }
    }

    public EncounterResult attack(RPGCharacter other) {
        if (other == null) {
            throw new IllegalArgumentException("target must not be null");
        }
        if (other == this) {
            throw new IllegalArgumentException("a character cannot attack itself");
        }

        RPGCharacter first = this.id < other.id ? this : other;
        RPGCharacter second = this.id < other.id ? other : this;

        synchronized (first) {
            synchronized (second) {
                if (this.health == 0 || other.health == 0) {
                    return new EncounterResult(
                            0, false, snapshotLocked(), other.snapshotLocked());
                }

                long rawDamage = (long) this.attackPower - (long) other.defense;
                if (rawDamage < 0L) {
                    rawDamage = 0L;
                }
                int damage = rawDamage >= other.health
                        ? other.health
                        : (int) rawDamage;
                int resultingHealth = other.health - damage;
                boolean causedDeath = other.health > 0 && resultingHealth == 0;

                Advancement rewardPlan = null;
                if (causedDeath) {
                    rewardPlan = planAdvancement(
                            this.level, this.experience,
                            this.attackPower, this.defense, 10L);
                }

                other.health = resultingHealth;
                if (rewardPlan != null) {
                    this.applyAdvancement(rewardPlan);
                }

                return new EncounterResult(
                        damage, causedDeath, snapshotLocked(), other.snapshotLocked());
            }
        }
    }

    public int heal() {
        synchronized (this) {
            if (health == 0) {
                return 0;
            }
            health = health >= 90 ? 100 : health + 10;
            return health;
        }
    }

    public void gainExperience(long amount) {
        if (amount < 0L) {
            throw new IllegalArgumentException("experience amount must be nonnegative");
        }

        synchronized (this) {
            if (health == 0) {
                throw new IllegalStateException("a dead character cannot gain experience");
            }
            Advancement plan = planAdvancement(
                    level, experience, attackPower, defense, amount);
            applyAdvancement(plan);
        }
    }

    public Snapshot snapshot() {
        synchronized (this) {
            return snapshotLocked();
        }
    }

    private Snapshot snapshotLocked() {
        return new Snapshot(
                name, id, health, attackPower, defense, level, experience, health > 0);
    }

    private void applyAdvancement(Advancement plan) {
        level = plan.level;
        experience = plan.experience;
        attackPower = plan.attackPower;
        defense = plan.defense;
    }

    private static Advancement planAdvancement(
            int level, long experience, int attackPower, int defense, long amount) {
        if (amount > Long.MAX_VALUE - experience) {
            throw new ArithmeticException("experience overflow");
        }

        long totalExperience = experience + amount;
        long levelsGained = totalExperience / 100L;
        long remainingExperience = totalExperience % 100L;

        if (levelsGained > (long) Integer.MAX_VALUE - level) {
            throw new ArithmeticException("level overflow");
        }

        long resultingAttackPower = (long) attackPower + levelsGained * 2L;
        long resultingDefense = (long) defense + levelsGained;

        if (resultingAttackPower > Integer.MAX_VALUE) {
            throw new ArithmeticException("attack power overflow");
        }
        if (resultingDefense > Integer.MAX_VALUE) {
            throw new ArithmeticException("defense overflow");
        }

        return new Advancement(
                level + (int) levelsGained,
                remainingExperience,
                (int) resultingAttackPower,
                (int) resultingDefense);
    }

    private static final class Advancement {
        private final int level;
        private final long experience;
        private final int attackPower;
        private final int defense;

        private Advancement(int level, long experience, int attackPower, int defense) {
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
        public final int level;
        public final long experience;
        public final boolean alive;

        private Snapshot(
                String name, long id, int health, int attackPower, int defense,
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

    public static final class EncounterResult {
        public final int appliedDamage;
        public final boolean causedDeath;
        public final Snapshot attackerSnapshot;
        public final Snapshot targetSnapshot;

        private EncounterResult(
                int appliedDamage, boolean causedDeath,
                Snapshot attackerSnapshot, Snapshot targetSnapshot) {
            this.appliedDamage = appliedDamage;
            this.causedDeath = causedDeath;
            this.attackerSnapshot = attackerSnapshot;
            this.targetSnapshot = targetSnapshot;
        }

        public int getAppliedDamage() {
            return appliedDamage;
        }

        public boolean isCausedDeath() {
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
