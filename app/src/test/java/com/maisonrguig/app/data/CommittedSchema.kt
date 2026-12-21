package com.maisonrguig.app.data

import android.database.sqlite.SQLiteDatabase
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

/** Creates the tables of a released schema version exactly as the committed app/schemas file describes them. */
object CommittedSchema {
    fun createTables(sqlite: SQLiteDatabase, version: Int) {
        val schema =
            Json.parseToJsonElement(File("schemas/com.maisonrguig.app.data.local.AppDatabase/$version.json").readText())
                .jsonObject.getValue("database").jsonObject
        for (entity in schema.getValue("entities").jsonArray) {
            val table = entity.jsonObject.getValue("tableName").jsonPrimitive.content
            sqlite.execSQL(entity.jsonObject.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table))
            entity.jsonObject["indices"]?.jsonArray?.forEach { index ->
                sqlite.execSQL(index.jsonObject.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table))
            }
        }
        schema.getValue("setupQueries").jsonArray.forEach { sqlite.execSQL(it.jsonPrimitive.content) }
    }
}
