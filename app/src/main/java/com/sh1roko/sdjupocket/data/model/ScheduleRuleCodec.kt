package com.sh1roko.sdjupocket.data.model

import com.sh1roko.sdjupocket.school.SchoolId
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

/** Shared by the local rule table, saved editor target, and encrypted backup. */
internal object ScheduleRuleCodec {
    const val MAX_BYTES = 12 * 1024

    // The table and archive envelope can be read before the active school adapter is bound.
    // Keep the original school's five-slot format strict. Each adapter checks its actual range.
    fun storageSlots(school: SchoolId): Int = if (school == SchoolId.Sdju) 5 else 16

    fun encode(rule: ScheduleRule, slotCount: Int = 5): ByteArray = with(rule) {
        validateSlots(slotCount)
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { out ->
            out.writeByte(1)
            out.writeUTF(kind.name)
            out.writeUTF(term)
            out.writeUTF(customId)
            out.writeLong(updatedAt)
            out.writeBoolean(enabled)
            out.writeUTF(target)
            out.writeByte(weekday)
            out.writeByte(slot)
            out.writeByte(span)
            out.writeByte(weeks.size)
            weeks.sorted().forEach { out.writeByte(it) }
            out.writeUTF(name)
            out.writeBoolean(place != null)
            place?.let(out::writeUTF)
            out.writeUTF(teacher)
            out.writeUTF(note)
        }
        bytes.toByteArray()
    }

    fun decode(bytes: ByteArray, slotCount: Int = 5): ScheduleRule {
        require(bytes.size in 1..MAX_BYTES)
        return DataInputStream(ByteArrayInputStream(bytes)).run {
            require(readUnsignedByte() == 1)
            val rule = ScheduleRule(
                kind = RuleKind.valueOf(readUTF()), term = readUTF(), customId = readUTF(),
                updatedAt = readLong(), enabled = readBoolean(), target = readUTF(),
                weekday = readUnsignedByte(), slot = readUnsignedByte(), span = readUnsignedByte(),
                weeks = buildSet {
                    repeat(readUnsignedByte()) { require(add(readUnsignedByte())) }
                },
                name = readUTF(), place = if (readBoolean()) readUTF() else null,
                teacher = readUTF(), note = readUTF(),
            )
            require(available() == 0)
            rule.validateSlots(slotCount)
            rule
        }
    }
}
