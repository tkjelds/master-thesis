@RPGCharacter.ThreadSafe
public class RPGCharacter {
    @interface ThreadSafe {}

    private final String name;
    private final long id = System.nanoTime() * 1_000_000L + Thread.currentThread().getId();
    private int health;
    private int attackPower;
    private int defense;
    private volatile long experience;
    private volatile int level;

    public RPGCharacter(String name, int health, int attackPower, int defense) {
        if (name == null || name.isEmpty()) {
            throw new IllegalArgumentException("Name cannot be null or empty");
        }
        if (health < 1 || health > 100) {
            throw new IllegalArgumentException("Health must be between 1 and 100");
        }
        if (attackPower < 0) {
            throw new IllegalArgumentException("Attack power cannot be negative");
        }
        if (defense < 0) {
            throw new IllegalArgumentException("Defense cannot be negative");
        }
        this.name = name;
        this.health = health;
        this.attackPower = attackPower;
        this.defense = defense;
        this.level = 1;
    }

    public AttackResult attack(RPGCharacter other) {
        if (other == null || this == other) {
            throw new IllegalArgumentException("Invalid target");
        }
        synchronized (other.id) {
            if (this.health <= 0 || other.health <= 0) {
                return new AttackResult(false, this.snapshot(), other.snapshot());
            }
            int damage = Math.max(0, this.attackPower - other.defense);
            int newHealth = other.health - damage;
            boolean isDead = newHealth <= 0;
            if (isDead) {
                newHealth = 0;
                this.gainExperience(10);
            }
            other.health = newHealth;
            return new AttackResult(isDead, this.snapshot(), other.snapshot());
        }
    }

    public int heal() {
        synchronized (this) {
            if (this.health <= 0) {
                return this.health;
            }
            int newHealth = Math.min(100, this.health + 10);
            this.health = newHealth;
            return newHealth;
        }
    }

    public void gainExperience(long amount) {
        synchronized (this) {
            if (this.health <= 0) {
                throw new IllegalStateException("Cannot gain experience on a dead character");
            }
            if (amount < 0) {
                throw new IllegalArgumentException("Experience amount cannot be negative");
            }
            this.experience += amount;
            while (this.experience >= 100) {
                this.level++;
                this.experience -= 100;
                this.attackPower += 2;
                this.defense += 1;
            }
        }
    }

    public RPGCharacterSnapshot snapshot() {
        synchronized (this) {
            return new RPGCharacterSnapshot(this.name, this.id, this.health, this.attackPower, this.defense, this.level, this.experience, this.health > 0);
        }
    }

    private static final class AttackResult {
        private final boolean isDead;
        private final RPGCharacterSnapshot attackerSnapshot;
        private final RPGCharacterSnapshot targetSnapshot;

        public AttackResult(boolean isDead, RPGCharacterSnapshot attackerSnapshot, RPGCharacterSnapshot targetSnapshot) {
            this.isDead = isDead;
            this.attackerSnapshot = attackerSnapshot;
            this.targetSnapshot = targetSnapshot;
        }

        public boolean isDead() {
            return isDead;
        }

        public RPGCharacterSnapshot getAttackerSnapshot() {
            return attackerSnapshot;
        }

        public RPGCharacterSnapshot getTargetSnapshot() {
            return targetSnapshot;
        }
    }

    private static final class RPGCharacterSnapshot {
        private final String name;
        private final long id;
        private final int health;
        private final int attackPower;
        private final int defense;
        private final int level;
        private final long experience;
        private final boolean alive;

        public RPGCharacterSnapshot(String name, long id, int health, int attackPower, int defense, int level, long experience, boolean alive) {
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
}
