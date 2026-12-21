@RPGCharacter.ThreadSafe
public final class RPGCharacter {
    @interface ThreadSafe {}

    private static final Object ID_LOCK = new Object();
    private static long nextId = 0;
    private static boolean idsExhausted = false;

    private final Object lock = new Object();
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
            throw new IllegalArgumentException("name must not be empty");
        }
        if (health < 1 || health > 100) {
            throw new IllegalArgumentException("health must be in 1..100");
        }
        if (attackPower < 0 || defense < 0) {
            throw new IllegalArgumentException("attributes must be nonnegative");
        }

        this.id = allocateId();
        this.name = name;
        this.health = health;
        this.attackPower = attackPower;
        this.defense = defense;
        this.level = 1;
        this.experience = 0;
    }

    private static long allocateId() {
        synchronized (ID_LOCK) {
            if (idsExhausted) {
                throw new IllegalStateException("character IDs exhausted");
            }
            long id = nextId;
            if (nextId == Long.MAX_VALUE) {
                idsExhausted = true;
            } else {
                nextId++;
            }
            return id;
        }
    }

    public EncounterResult attack(RPGCharacter other) {
        if (other == null) {
            throw new NullPointerException("other");
        }
        if (other == this) {
            throw new IllegalArgumentException("cannot attack self");
        }

        RPGCharacter first = id < other.id ? this : other;
        RPGCharacter second = id < other.id ? other : this;
        synchronized (first.lock) {
            synchronized (second.lock) {
                if (health == 0 || other.health == 0) {
                    return new EncounterResult(
                            0, false, snapshotLocked(), other.snapshotLocked());
                }

                int damage = attackPower > other.defense
                        ? attackPower - other.defense : 0;
                if (damage > other.health) {
                    damage = other.health;
                }
                boolean causedDeath = damage == other.health;
                ExperienceUpdate reward = causedDeath ? prepareExperience(10) : null;

                other.health -= damage;
                if (reward != null) {
                    applyExperience(reward);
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
            throw new IllegalArgumentException("amount must be nonnegative");
        }
        synchronized (lock) {
            if (health == 0) {
                throw new IllegalStateException("dead characters cannot gain experience");
            }
            applyExperience(prepareExperience(amount));
        }
    }

    public Snapshot snapshot() {
        synchronized (lock) {
            return snapshotLocked();
        }
    }

    private ExperienceUpdate prepareExperience(long amount) {
        long remainder = experience + amount % 100;
        long levelsGained = amount / 100 + remainder / 100;

        if (levelsGained > Long.MAX_VALUE - level
                || levelsGained > (Integer.MAX_VALUE - attackPower) / 2
                || levelsGained > Integer.MAX_VALUE - defense) {
            throw new ArithmeticException("level or attribute overflow");
        }

        return new ExperienceUpdate(
                level + levelsGained,
                attackPower + (int) (levelsGained * 2),
                defense + (int) levelsGained,
                remainder % 100);
    }

    private void applyExperience(ExperienceUpdate update) {
        level = update.level;
        attackPower = update.attackPower;
        defense = update.defense;
        experience = update.experience;
    }

    private Snapshot snapshotLocked() {
        return new Snapshot(
                name, id, health, attackPower, defense, level, experience, health > 0);
    }

    private static final class ExperienceUpdate {
        private final long level;
        private final int attackPower;
        private final int defense;
        private final long experience;

        private ExperienceUpdate(long level, int attackPower, int defense, long experience) {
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
        public final long level;
        public final long experience;
        public final boolean alive;

        private Snapshot(String name, long id, int health, int attackPower, int defense,
                         long level, long experience, boolean alive) {
            this.name = name;
            this.id = id;
            this.health = health;
            this.attackPower = attackPower;
            this.defense = defense;
            this.level = level;
            this.experience = experience;
            this.alive = alive;
        }
    }

    public static final class EncounterResult {
        public final int damage;
        public final boolean causedDeath;
        public final Snapshot attacker;
        public final Snapshot target;

        private EncounterResult(int damage, boolean causedDeath,
                                Snapshot attacker, Snapshot target) {
            this.damage = damage;
            this.causedDeath = causedDeath;
            this.attacker = attacker;
            this.target = target;
        }
    }
}
