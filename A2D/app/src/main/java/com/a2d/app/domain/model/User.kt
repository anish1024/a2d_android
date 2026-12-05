package com.a2d.app.domain.model

data class User(
    val userId: String,
    val email: String,
    val passwordHash: String = "",
    val pinHash: String = "",
    val group: UserGroup = UserGroup.USER
)