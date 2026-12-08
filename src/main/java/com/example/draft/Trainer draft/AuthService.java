package com.example.draft.trainer;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.Optional;

/** Пользователи хранятся в таблице Users, пароль — PBKDF2-HMAC-SHA256 с солью. */
@Service
public class AuthService {

    private static final int ITERATIONS = 120_000;
    private static final int KEY_BITS = 256;

    public record AuthResult(boolean success, String login, String message) {}

    private final JdbcClient jdbc;
    private final SecureRandom random = new SecureRandom();

    public AuthService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public AuthResult register(String login, String password) {
        String cleanLogin = login == null ? "" : login.trim();
        String cleanPassword = password == null ? "" : password.trim();

        String error = validate(cleanLogin, cleanPassword);
        if (error != null) return new AuthResult(false, null, "Ошибка регистрации: " + error);

        if (findId(cleanLogin).isPresent())
            return new AuthResult(false, null,
                    "Ошибка регистрации: пользователь с логином \"" + cleanLogin + "\" уже существует.");

        try {
            jdbc.sql("INSERT INTO Users (login, password_hash) VALUES (:login, :hash)")
                    .param("login", cleanLogin)
                    .param("hash", hash(cleanPassword))
                    .update();
        } catch (Exception e) {
            return new AuthResult(false, null, "Ошибка сохранения пользователя: " + e.getMessage());
        }

        return new AuthResult(true, cleanLogin,
                "Регистрация прошла успешно! Аккаунт \"" + cleanLogin + "\" сохранён.");
    }

    public AuthResult login(String login, String password) {
        String cleanLogin = login == null ? "" : login.trim();
        String cleanPassword = password == null ? "" : password.trim();

        if (cleanLogin.isEmpty() || cleanPassword.isEmpty())
            return new AuthResult(false, null, "Ошибка входа: логин и пароль не могут быть пустыми.");

        Optional<String> stored = jdbc.sql("SELECT password_hash FROM Users WHERE login = :login")
                .param("login", cleanLogin)
                .query(String.class).optional();

        if (stored.isEmpty())
            return new AuthResult(false, null,
                    "Ошибка входа: пользователь с логином \"" + cleanLogin + "\" не найден.");

        if (!matches(cleanPassword, stored.get()))
            return new AuthResult(false, null, "Ошибка входа: неверный пароль.");

        return new AuthResult(true, cleanLogin,
                "Успешный вход! Добро пожаловать в тренажёр, " + cleanLogin + "!");
    }

    public Optional<Integer> findId(String login) {
        return jdbc.sql("SELECT id FROM Users WHERE login = :login")
                .param("login", login)
                .query(Integer.class).optional();
    }

    public int requireId(String login) {
        return findId(login).orElseThrow(
                () -> new NotFoundException("Пользователь не найден: " + login));
    }

    private static String validate(String login, String password) {
        if (login.length() < 3) return "Логин должен содержать минимум 3 символа.";
        if (!login.matches("[А-Яа-яA-Za-z0-9_.-]+"))
            return "Логин может содержать только латиницу, кириллицу, цифры, точку, дефис и подчёркивание.";
        if (password.length() < 4) return "Пароль должен содержать минимум 4 символа.";
        if (password.contains(" ")) return "Пароль не должен содержать пробелы.";
        return null;
    }

    private String hash(String password) {
        byte[] salt = new byte[16];
        random.nextBytes(salt);
        byte[] key = pbkdf2(password, salt, ITERATIONS);
        return "pbkdf2:" + ITERATIONS + ":"
                + Base64.getEncoder().encodeToString(salt) + ":"
                + Base64.getEncoder().encodeToString(key);
    }

    private static boolean matches(String password, String stored) {
        String[] parts = stored.split(":");
        if (parts.length != 4 || !"pbkdf2".equals(parts[0])) return false;
        try {
            int iterations = Integer.parseInt(parts[1]);
            byte[] salt = Base64.getDecoder().decode(parts[2]);
            byte[] expected = Base64.getDecoder().decode(parts[3]);
            return MessageDigest.isEqual(expected, pbkdf2(password, salt, iterations));
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static byte[] pbkdf2(String password, byte[] salt, int iterations) {
        try {
            PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), salt, iterations, KEY_BITS);
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } catch (Exception e) {
            throw new IllegalStateException("PBKDF2 недоступен", e);
        }
    }

    static byte[] keyOf(String password, byte[] salt) {
        return pbkdf2(password, salt, ITERATIONS);
    }

    static boolean sameKey(byte[] a, byte[] b) {
        return Arrays.equals(a, b);
    }
}
