@RPGCharacter.ThreadSafe
public final class RPGCharacter {
    @interface ThreadSafe {}

    private static final Object ID_LOCK = new Object();
    private static long nextCharacterId = 1L;
    private static boolean characterIdsExhausted;

    private final long id;
    private final String name;

    private int health;
    private int attackPower;
    private int defense;
    private long level;
    private long experience;

    public RPGCharacter(String name, int health, int attackPower, int defense) {
        if (name == null || name.length() == 0) {
            throw new IllegalArgumentException("Name must be non-null and nonempty");
        }
        if (health < 1 || health > 100) {
            throw new IllegalArgumentException("Health must be in 1..100");
        }
        if (attackPower < 0 || defense < 0) {
            throw new IllegalArgumentException("Attack power and defense must be nonnegative");
        }

        this.id = allocateId();
        this.name = name;
        this.health = health;
        this.attackPower = attackPower;
        this.defense = defense;
        this.level = 1L;
        this.experience = 0L;
    }

    private static long allocateId() {
        synchronized (ID_LOCK) {
            if (characterIdsExhausted) {
                throw new IllegalStateException("Character ID space exhausted");
            }

            long allocated = nextCharacterId;
            if (allocated == Long.MAX_VALUE) {
                characterIdsExhausted = true;
            } else {
                nextCharacterId = allocated + 1L;
            }
            return allocated;
        }
    }

    public EncounterResult attack(RPGCharacter other) {
        if (other == null) {
            throw new IllegalArgumentException("Target must not be null");
        }
        if (other == this) {
            throw new IllegalArgumentException("A character cannot attack itself");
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

    private EncounterResult encounterLocked(RPGCharacter target) {
        if (health == 0 || target.health == 0) {
            return new EncounterResult(
                    0,
                    false,
                    snapshotLocked(),
                    target.snapshotLocked());
        }

        int rawDamage = attackPower - target.defense;
        int potentialDamage = rawDamage > 0 ? rawDamage : 0;
        int appliedDamage = potentialDamage < target.health
                ? potentialDamage
                : target.health;
        boolean causedDeath = appliedDamage > 0 && appliedDamage == target.health;

        Progression reward = causedDeath ? progressionFor(10L) : null;

        target.health -= appliedDamage;
        if (causedDeath) {
            applyProgression(reward);
        }

        return new EncounterResult(
                appliedDamage,
                causedDeath,
                snapshotLocked(),
                target.snapshotLocked());
    }

    public int heal() {
        synchronized (this) {
            if (health == 0) {
                return 0;
            }
            health = health > 90 ? 100 : health + 10;
            return health;
        }
    }

    public void gainExperience(long amount) {
        if (amount < 0L) {
            throw new IllegalArgumentException("Experience amount must be nonnegative");
        }

        synchronized (this) {
            if (health == 0) {
                throw new IllegalStateException("A dead character cannot gain experience");
            }
            Progression progression = progressionFor(amount);
            applyProgression(progression);
        }
    }

    private Progression progressionFor(long amount) {
        long remainderTotal = (amount % 100L) + experience;
        long levelsGained = (amount / 100L) + (remainderTotal / 100L);
        long newExperience = remainderTotal % 100L;

        if (levelsGained > Long.MAX_VALUE - level) {
            throw new ArithmeticException("Level overflow");
        }

        long attackLevelCapacity = (Integer.MAX_VALUE - (long) attackPower) / 2L;
        long defenseLevelCapacity = Integer.MAX_VALUE - (long) defense;
        if (levelsGained > attackLevelCapacity || levelsGained > defenseLevelCapacity) {
            throw new ArithmeticException("Attack power or defense overflow");
        }

        long newAttackPower = attackPower + levelsGained * 2L;
        long newDefense = defense + levelsGained;

        return new Progression(
                level + levelsGained,
                newExperience,
                (int) newAttackPower,
                (int) newDefense);
    }

    private void applyProgression(Progression progression) {
        level = progression.level;
        experience = progression.experience;
        attackPower = progression.attackPower;
        defense = progression.defense;
    }

    public Snapshot snapshot() {
        synchronized (this) {
            return snapshotLocked();
        }
    }

    private Snapshot snapshotLocked() {
        return new Snapshot(
                name,
                id,
                health,
                attackPower,
                defense,
                level,
                experience,
                health > 0);
    }

    private static final class Progression {
        private final long level;
        private final long experience;
        private final int attackPower;
        private final int defense;

        private Progression(long level, long experience, int attackPower, int defense) {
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

        private Snapshot(
                String name,
                long id,
                int health,
                int attackPower,
                int defense,
                long level,
                long experience,
                boolean alive) {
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
        public final int appliedDamage;
        public final boolean causedDeath;
        public final Snapshot attackerSnapshot;
        public final Snapshot targetSnapshot;

        private EncounterResult(
                int appliedDamage,
                boolean causedDeath,
                Snapshot attackerSnapshot,
                Snapshot targetSnapshot) {
            this.appliedDamage = appliedDamage;
            this.causedDeath = causedDeath;
            this.attackerSnapshot = attackerSnapshot;
            this.targetSnapshot = targetSnapshot;
        }

        public int getAppliedDamage() {
            return appliedDamage;
        }

        public int getDamage() {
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
