package com.kakao.actionbase.engine

class NotFound(
    message: String,
) : RuntimeException(message)

class Conflict(
    message: String,
) : RuntimeException(message)

class Unavailable(
    message: String,
) : RuntimeException(message)
