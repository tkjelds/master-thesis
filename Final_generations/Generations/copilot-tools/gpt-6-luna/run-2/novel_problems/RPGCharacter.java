@RPGCharacter.ThreadSafe
public final class RPGCharacter {
    @interface ThreadSafe {}

    private static final Object ID_LOCK = new Object();
    private static long nextId = 1L;
    private static boolean idsExhausted;

    private final String name;
    private final long id;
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
        if (attackPower < 0 || defense < 0) {
            throw new IllegalArgumentException("attack power and defense must be nonnegative");
        }

        this.name = name;
        this.id = allocateId();
        this.health = health;
        this.attackPower = attackPower;
        this.defense = defense;
        this.level = 1;
        this.experience = 0L;
    }

    private static long allocateId() {
        synchronized (ID_LOCK) {
            if (idsExhausted) {
                throw new IllegalStateException("character IDs exhausted");
            }
            long allocated = nextId;
            if (nextId == Long.MAX_VALUE) {
                idsExhausted = true;
            } else {
                nextId++;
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

        RPGCharacter first = id < other.id ? this : other;
        RPGCharacter second = id < other.id ? other : this;

        synchronized (first) {
            synchronized (second) {
                if (health == 0 || other.health == 0) {
                    return new EncounterResult(
                        0, false, new Snapshot(this), new Snapshot(other));
                }

                int rawDamage = attackPower > other.defense
                    ? attackPower - other.defense
                    : 0;
                int appliedDamage = rawDamage < other.health
                    ? rawDamage
                    : other.health;
                int resultingHealth = other.health - appliedDamage;
                boolean causedDeath = resultingHealth == 0;

                ExperienceUpdate reward = causedDeath
                    ? calculateExperience(experience, level, attackPower, defense, 10L)
                    : null;

                other.health = resultingHealth;
                if (causedDeath) {
                    experience = reward.experience;
                    level = reward.level;
                    attackPower = reward.attackPower;
                    defense = reward.defense;
                }

                return new EncounterResult(
                    appliedDamage,
                    causedDeath,
                    new Snapshot(this),
                    new Snapshot(other));
            }
        }
    }

    public int heal() {
        synchronized (this) {
            if (health == 0) {
                return 0;
            }
            health = health <= 90 ? health + 10 : 100;
            return health;
        }
    }

    public void gainExperience(long amount) {
        synchronized (this) {
            if (health == 0) {
                throw new IllegalStateException("a dead character cannot gain experience");
            }
            if (amount < 0) {
                throw new IllegalArgumentException("experience amount must be nonnegative");
            }

            ExperienceUpdate update =
                calculateExperience(experience, level, attackPower, defense, amount);
            experience = update.experience;
            level = update.level;
            attackPower = update.attackPower;
            defense = update.defense;
        }
    }

    public Snapshot snapshot() {
        synchronized (this) {
            return new Snapshot(this);
        }
    }

    private static ExperienceUpdate calculateExperience(
        long currentExperience,
        int currentLevel,
        int currentAttackPower,
        int currentDefense,
        long amount
    ) {
        long totalRemainder = currentExperience + amount % 100L;
        long levelsGained = amount / 100L + totalRemainder / 100L;
        long newExperience = totalRemainder % 100L;
        long newLevel = (long) currentLevel + levelsGained;
        long newAttackPower = (long) currentAttackPower + levelsGained * 2L;
        long newDefense = (long) currentDefense + levelsGained;

        if (newLevel > Integer.MAX_VALUE
            || newAttackPower > Integer.MAX_VALUE
            || newDefense > Integer.MAX_VALUE) {
            throw new ArithmeticException("level or combat statistic overflow");
        }

        return new ExperienceUpdate(
            (int) newLevel,
            (int) newAttackPower,
            (int) newDefense,
            newExperience);
    }

    private static final class ExperienceUpdate {
        private final int level;
        private final int attackPower;
        private final int defense;
        private final long experience;

        private ExperienceUpdate(
            int level,
            int attackPower,
            int defense,
            long experience
        ) {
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

        private Snapshot(RPGCharacter character) {
            this.name = character.name;
            this.id = character.id;
            this.health = character.health;
            this.attackPower = character.attackPower;
            this.defense = character.defense;
            this.level = character.level;
            this.experience = character.experience;
            this.alive = character.health > 0;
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
        public final Snapshot attacker;
        public final Snapshot target;

        private EncounterResult(
            int damage,
            boolean causedDeath,
            Snapshot attacker,
            Snapshot target
        ) {
            this.damage = damage;
            this.causedDeath = causedDeath;
            this.attacker = attacker;
            this.target = target;
        }

        public int getDamage() {
            return damage;
        }

        public boolean causedDeath() {
            return causedDeath;
        }

        public Snapshot getAttackerSnapshot() {
            return attacker;
        }

        public Snapshot getTargetSnapshot() {
            return target;
        }
    }
}
