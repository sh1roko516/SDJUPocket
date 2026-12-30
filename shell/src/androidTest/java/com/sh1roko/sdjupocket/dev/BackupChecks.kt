package com.sh1roko.sdjupocket.dev

import android.content.Context

private fun fixtureBackup(context: Context, shelf: ExtensionShelf, service: Entry) =
    PluginBackup(shelf, ServiceInterpreter { bytes, depth, exchange ->
        ComputeRunner.run(context, bytes, depth = depth, exchange = exchange)
    }, service, shelf.load().revision, service.digest)

internal suspend fun exportScheduleFixture(context: Context, shelf: ExtensionShelf, service: Entry): ByteArray {
    val archive = fixtureBackup(context, shelf, service).export("", "backup-fixture".toCharArray())
    check(!archive.decodeToString().contains("新课"))
    return archive
}

internal suspend fun restoreScheduleFixture(context: Context, shelf: ExtensionShelf, service: Entry, archive: ByteArray) {
    val backup = fixtureBackup(context, shelf, service)
    suspend fun inspect() = backup.preview("", "backup-fixture".toCharArray(), archive)
    val discarded = inspect()
    check(discarded.added == 1 && discarded.skipped == 0)
    val confirmed = inspect()
    check(confirmed.added == 1)
    confirmed.confirm(shelf)
    val duplicate = inspect()
    check(duplicate.added == 0 && duplicate.skipped == 1)
}
