@RPGCharacter.ThreadSafe
public final class RPGCharacter {
    @interface ThreadSafe {}

    private static final Object ID_LOCK = new Object();
    private static long lastId = 0;

    private final Object lock = new Object();
    private final String name;
    private final long id;

    private int health;
    private int attackPower;
    private int defense;
    private int level;
    private long experience;

    public RPGCharacter(String name, int health, int attackPower, int defense) {
        if (name == null) {
            throw new NullPointerException("name");
        }
        if (name.length() == 0) {
            throw new IllegalArgumentException("name must not be empty");
        }
        if (health < 1 || health > 100) {
            throw new IllegalArgumentException("health must be in 1..100");
        }
        if (attackPower < 0 || defense < 0) {
            throw new IllegalArgumentException("stats must be nonnegative");
        }

        this.name = name;
        this.health = health;
        this.attackPower = attackPower;
        this.defense = defense;
        this.level = 1;
        this.experience = 0;
        this.id = allocateId();
    }

    private static long allocateId() {
        synchronized (ID_LOCK) {
            if (lastId == Long.MAX_VALUE) {
                throw new IllegalStateException("character IDs exhausted");
            }
            lastId++;
            return lastId;
        }
    }

    public EncounterResult attack(RPGCharacter other) {
        if (other == null) {
            throw new NullPointerException("other");
        }
        if (other == this) {
            throw new IllegalArgumentException("self-attacks are not allowed");
        }

        RPGCharacter first = id < other.id ? this : other;
        RPGCharacter second = id < other.id ? other : this;

        synchronized (first.lock) {
            synchronized (second.lock) {
                int damage = 0;
                boolean causedDeath = false;

                if (health > 0 && other.health > 0) {
                    int potentialDamage = attackPower > other.defense
                            ? attackPower - other.defense : 0;
                    damage = potentialDamage < other.health
                            ? potentialDamage : other.health;
                    causedDeath = damage > 0 && damage == other.health;

                    LevelUpdate reward = causedDeath
                            ? calculateExperienceUpdate(10) : null;

                    other.health -= damage;
                    if (reward != null) {
                        applyExperienceUpdate(reward);
                    }
                }

                return new EncounterResult(
                        damage, causedDeath, snapshotLocked(), other.snapshotLocked());
            }
        }
    }

    public int heal() {
        synchronized (lock) {
            if (health > 0) {
                health = health > 90 ? 100 : health + 10;
            }
            return health;
        }
    }

    public void gainExperience(long amount) {
        if (amount < 0) {
            throw new IllegalArgumentException("experience must be nonnegative");
        }
        synchronized (lock) {
            if (health == 0) {
                throw new IllegalStateException("dead characters cannot gain experience");
            }
            LevelUpdate update = calculateExperienceUpdate(amount);
            applyExperienceUpdate(update);
        }
    }

    public Snapshot snapshot() {
        synchronized (lock) {
            return snapshotLocked();
        }
    }

    // Called only while holding this character's lock.
    private LevelUpdate calculateExperienceUpdate(long amount) {
        if (amount > Long.MAX_VALUE - experience) {
            throw new ArithmeticException("experience overflow");
        }

        long total = experience + amount;
        long gainedLevels = total / 100;

        if (gainedLevels > Integer.MAX_VALUE - level
                || gainedLevels > (Integer.MAX_VALUE - attackPower) / 2
                || gainedLevels > Integer.MAX_VALUE - defense) {
            throw new ArithmeticException("level or stat overflow");
        }

        int levels = (int) gainedLevels;
        return new LevelUpdate(
                level + levels,
                attackPower + levels * 2,
                defense + levels,
                total % 100);
    }

    // Called only while holding this character's lock.
    private void applyExperienceUpdate(LevelUpdate update) {
        level = update.level;
        attackPower = update.attackPower;
        defense = update.defense;
        experience = update.experience;
    }

    // Called only while holding this character's lock.
    private Snapshot snapshotLocked() {
        return new Snapshot(
                name, id, health, attackPower, defense, level, experience, health > 0);
    }

    private static final class LevelUpdate {
        final int level;
        final int attackPower;
        final int defense;
        final long experience;

        LevelUpdate(int level, int attackPower, int defense, long experience) {
            this.level = level;
            this.attackPower = attackPower;
            this.defense = defense;
            this.experience = experience;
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

        private Snapshot(String name, long id, int health, int attackPower,
                         int defense, int level, long experience, boolean alive) {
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
