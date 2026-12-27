package com.sh1roko.sdjupocket.core.storage

import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.util.AtomicFile
import java.io.FileOutputStream

/** Use the owner's connection, including any outer transaction on the current thread. */
fun <T> SQLiteOpenHelper.writeTransaction(block: (SQLiteDatabase) -> T): T {
    val db = writableDatabase
    db.beginTransaction()
    try {
        val value = block(db)
        db.setTransactionSuccessful()
        return value
    } finally {
        db.endTransaction()
    }
}

/** The caller serializes access and must leave the stream open for finishWrite. */
fun AtomicFile.replaceContents(write: (FileOutputStream) -> Unit) {
    val output = startWrite()
    try {
        write(output)
        finishWrite(output)
    } catch (failure: Throwable) {
        failWrite(output)
        throw failure
    }
}
