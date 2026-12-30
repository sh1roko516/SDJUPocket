package com.sh1roko.sdjupocket.school

/** A host registration grants only the services actually wired for this school. */
internal enum class SchoolService {
    Notices, Schedule, Academic,
    // These implementations still use SDJU endpoints and account storage.
    Portal, Electricity, CampusCard, Payment, Map, MapLocation, Seats, SeatBooking,
}

internal class SchoolServices(val school: SchoolId, provided: Set<SchoolService>) {
    private val supported = provided.toSet()

    init {
        require(school == SchoolId.Sdju || portable.containsAll(supported)) {
            "当前学校不能使用上海电机学院专用服务"
        }
        require(SchoolService.Payment !in supported || SchoolService.CampusCard in supported)
        require(SchoolService.MapLocation !in supported || SchoolService.Map in supported)
        require(SchoolService.SeatBooking !in supported || SchoolService.Seats in supported)
    }

    operator fun contains(service: SchoolService) = service in supported
    val portal get() = SchoolService.Portal in supported
    val weChat get() = SchoolService.Electricity in supported || SchoolService.Payment in supported

    companion object {
        private val portable = setOf(SchoolService.Notices, SchoolService.Schedule, SchoolService.Academic)

        // Explicit opt-in keeps future services unavailable until an implementation is registered.
        val Sdju = SchoolServices(SchoolId.Sdju, setOf(
            SchoolService.Notices, SchoolService.Schedule, SchoolService.Academic,
            SchoolService.Portal, SchoolService.Electricity, SchoolService.CampusCard,
            SchoolService.Payment, SchoolService.Map, SchoolService.MapLocation,
            SchoolService.Seats, SchoolService.SeatBooking,
        ))
    }
}
