package com.example.draft;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Создаёт пустую базу целиком: если файла data/dota.db нет или в нём нет таблиц,
 * приложение поднимает схему само, а импортеры следом заполняют её данными OpenDota.
 */
@Component
@Order(0)
public class SchemaInitializer implements ApplicationRunner {

    private static final String[] DDL = {
            """
            CREATE TABLE IF NOT EXISTS Users (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                login TEXT NOT NULL UNIQUE,
                password_hash TEXT NOT NULL,
                current_level INTEGER NOT NULL DEFAULT 1,
                current_xp INTEGER NOT NULL DEFAULT 0,
                created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
            )
            """,
            """
            CREATE TABLE IF NOT EXISTS Heroes (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL UNIQUE,
                primary_attribute TEXT CHECK(primary_attribute IN ('STRENGTH', 'AGILITY', 'INTELLIGENCE', 'UNIVERSAL')),
                icon_path TEXT NOT NULL,
                roles_mask INTEGER NOT NULL DEFAULT 0,
                has_control INTEGER NOT NULL CHECK(has_control IN (0, 1)) DEFAULT 0,
                has_save INTEGER NOT NULL CHECK(has_save IN (0, 1)) DEFAULT 0
            )
            """,
            """
            CREATE TABLE IF NOT EXISTS Hero_Matchups (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                hero_a_id INTEGER NOT NULL,
                hero_b_id INTEGER NOT NULL,
                counter_coefficient REAL NOT NULL DEFAULT 0.0,
                synergy_coefficient REAL NOT NULL DEFAULT 0.0,
                description TEXT,
                sample_games INTEGER NOT NULL DEFAULT 0,
                FOREIGN KEY (hero_a_id) REFERENCES Heroes(id) ON DELETE CASCADE,
                FOREIGN KEY (hero_b_id) REFERENCES Heroes(id) ON DELETE CASCADE,
                CONSTRAINT unique_pair UNIQUE (hero_a_id, hero_b_id),
                CONSTRAINT strict_order CHECK (hero_a_id < hero_b_id)
            )
            """,
            """
            CREATE TABLE IF NOT EXISTS Hero_Positions(
                hero_id INTEGER NOT NULL, position INTEGER NOT NULL CHECK(position BETWEEN 1 AND 5),
                PRIMARY KEY(hero_id,position),
                FOREIGN KEY(hero_id) REFERENCES Heroes(id) ON DELETE CASCADE)
            """,
            """
            CREATE TABLE IF NOT EXISTS Hero_Roles(
                hero_id INTEGER NOT NULL, role TEXT NOT NULL, PRIMARY KEY(hero_id,role),
                FOREIGN KEY(hero_id) REFERENCES Heroes(id) ON DELETE CASCADE)
            """,
            """
            CREATE TABLE IF NOT EXISTS Patches (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                patch_name TEXT NOT NULL UNIQUE,
                release_date TEXT NOT NULL
            )
            """,
            """
            CREATE TABLE IF NOT EXISTS Meta_Stats (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                patch_id INTEGER NOT NULL,
                hero_id INTEGER NOT NULL,
                rank_tier TEXT NOT NULL CHECK(rank_tier IN ('HERALD_CRUSADER', 'ARCHON_LEGEND', 'ANCIENT_DIVINE', 'IMMORTAL')),
                winrate REAL NOT NULL,
                pickrate REAL NOT NULL,
                banrate REAL NOT NULL,
                sample_games INTEGER NOT NULL DEFAULT 0,
                FOREIGN KEY (patch_id) REFERENCES Patches(id) ON DELETE CASCADE,
                FOREIGN KEY (hero_id) REFERENCES Heroes(id) ON DELETE CASCADE
            )
            """,
            """
            CREATE TABLE IF NOT EXISTS Draft_Sessions (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                user_id INTEGER NOT NULL,
                total_score REAL NOT NULL,
                played_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
                mode TEXT, target_position INTEGER, user_rank INTEGER, grade TEXT,
                earned_points REAL DEFAULT 0, streak_after INTEGER DEFAULT 0,
                chosen_hero TEXT, calibration INTEGER DEFAULT 1,
                FOREIGN KEY (user_id) REFERENCES Users(id) ON DELETE CASCADE
            )
            """,
            """
            CREATE TABLE IF NOT EXISTS Draft_Picks (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                session_id INTEGER NOT NULL,
                hero_id INTEGER NOT NULL,
                team TEXT CHECK(team IN ('USER', 'ENEMY')),
                position INTEGER CHECK(position BETWEEN 1 AND 5),
                FOREIGN KEY (session_id) REFERENCES Draft_Sessions(id) ON DELETE CASCADE,
                FOREIGN KEY (hero_id) REFERENCES Heroes(id) ON DELETE CASCADE
            )
            """,
            """
            CREATE TABLE IF NOT EXISTS User_Pools (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                user_id INTEGER NOT NULL,
                pool_name TEXT NOT NULL,
                is_favorite INTEGER NOT NULL CHECK(is_favorite IN (0, 1)) DEFAULT 0,
                FOREIGN KEY (user_id) REFERENCES Users(id) ON DELETE CASCADE
            )
            """,
            """
            CREATE TABLE IF NOT EXISTS Pool_Heroes (
                pool_id INTEGER NOT NULL,
                hero_id INTEGER NOT NULL,
                PRIMARY KEY (pool_id, hero_id),
                FOREIGN KEY (pool_id) REFERENCES User_Pools(id) ON DELETE CASCADE,
                FOREIGN KEY (hero_id) REFERENCES Heroes(id) ON DELETE CASCADE
            )
            """,
            """
            CREATE TABLE IF NOT EXISTS Achievements (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                title TEXT NOT NULL UNIQUE,
                description TEXT NOT NULL,
                badge_icon TEXT NOT NULL,
                rarity_tier TEXT CHECK(rarity_tier IN ('BRONZE', 'SILVER', 'GOLD')),
                max_progress INTEGER NOT NULL DEFAULT 1
            )
            """,
            """
            CREATE TABLE IF NOT EXISTS User_Achievements (
                user_id INTEGER NOT NULL,
                achievement_id INTEGER NOT NULL,
                current_progress INTEGER NOT NULL DEFAULT 0,
                unlocked_at TIMESTAMP,
                PRIMARY KEY (user_id, achievement_id),
                FOREIGN KEY (user_id) REFERENCES Users(id) ON DELETE CASCADE,
                FOREIGN KEY (achievement_id) REFERENCES Achievements(id) ON DELETE CASCADE
            )
            """,
    };

    private final JdbcClient jdbc;

    public SchemaInitializer(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void run(ApplicationArguments args) {
        for (String ddl : DDL) jdbc.sql(ddl).update();
    }
}
