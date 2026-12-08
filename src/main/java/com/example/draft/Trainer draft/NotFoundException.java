package com.example.draft.trainer;

/** Запрошенная сущность (пользователь) не найдена — отдаётся как HTTP 404. */
class NotFoundException extends RuntimeException {
    NotFoundException(String message) {
        super(message);
    }
}
