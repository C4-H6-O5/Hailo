package com.hailo.app.data

import android.content.Context
import androidx.room3.Room
import androidx.room3.RoomDatabase

fun getDatabaseBuilder(context: Context): RoomDatabase.Builder<HailoDatabase> {
    val appContext = context.applicationContext
    val dbFile = appContext.getDatabasePath("hailo.db")
    return Room.databaseBuilder<HailoDatabase>(context = appContext, name = dbFile.absolutePath)
}
