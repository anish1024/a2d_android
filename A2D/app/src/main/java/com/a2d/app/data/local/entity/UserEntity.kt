package com.a2d.app.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "users")
data class UserEntity(
    @PrimaryKey val userId: String,
    val email: String,
    val passwordHash: String,
    @ColumnInfo(name = "pin_hash") val pinHash: String = "",
    val group: String = "user"
)