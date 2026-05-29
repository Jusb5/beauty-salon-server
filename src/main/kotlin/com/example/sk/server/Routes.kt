package com.example.sk.server

import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.transactions.transaction
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter

private val WORK_START = LocalTime.of(9, 0)
private val WORK_END = LocalTime.of(20, 0)
private val SLOT_INTERVAL_MINUTES = 30

fun Application.configureRouting() {
    routing {
        post("/api/auth/register") {
            val request = call.receive<RegisterRequest>()
            if (request.name.isBlank() || request.phone.isBlank() || request.password.length < 4) {
                return@post call.respond(
                    HttpStatusCode.BadRequest,
                    ErrorResponse("Заполните имя, телефон и пароль (минимум 4 символа)"),
                )
            }
            val phone = request.phone.trim()
            val exists = transaction {
                Users.selectAll().where { Users.phone eq phone }.count() > 0
            }
            if (exists) {
                return@post call.respond(HttpStatusCode.Conflict, ErrorResponse("Пользователь с таким телефоном уже существует"))
            }
            val user = transaction {
                val id = Users.insert {
                    it[name] = request.name.trim()
                    it[Users.phone] = phone
                    it[passwordHash] = hashPassword(request.password)
                } get Users.id
                UserDto(id = id.value, name = request.name.trim(), phone = phone)
            }
            call.respond(HttpStatusCode.Created, user)
        }

        post("/api/auth/login") {
            val request = call.receive<LoginRequest>()
            if (request.phone.isBlank() || request.password.isBlank()) {
                return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("Введите телефон и пароль"))
            }
            val hash = hashPassword(request.password)
            val user = transaction {
                Users.selectAll()
                    .where { (Users.phone eq request.phone.trim()) and (Users.passwordHash eq hash) }
                    .singleOrNull()
                    ?.let { row ->
                        UserDto(
                            id = row[Users.id].value,
                            name = row[Users.name],
                            phone = row[Users.phone],
                        )
                    }
            }
            if (user == null) {
                call.respond(HttpStatusCode.Unauthorized, ErrorResponse("Неверный телефон или пароль"))
            } else {
                call.respond(user)
            }
        }

        get("/api/services/search") {
            val query = call.request.queryParameters["q"]?.trim().orEmpty()
            if (query.isEmpty()) {
                return@get call.respond(emptyList<ServiceDto>())
            }
            val pattern = "%${query.lowercase()}%"
            val services = transaction {
                Services.selectAll()
                    .where {
                        (Services.name.lowerCase() like pattern) or
                            (Services.description.lowerCase() like pattern)
                    }
                    .map { row ->
                        ServiceDto(
                            id = row[Services.id].value,
                            name = row[Services.name],
                            description = row[Services.description],
                            durationMinutes = row[Services.durationMinutes],
                            price = row[Services.price],
                        )
                    }
            }
            call.respond(services)
        }

        get("/api/services") {
            val services = transaction {
                Services.selectAll().map { row ->
                    ServiceDto(
                        id = row[Services.id].value,
                        name = row[Services.name],
                        description = row[Services.description],
                        durationMinutes = row[Services.durationMinutes],
                        price = row[Services.price],
                    )
                }
            }
            call.respond(services)
        }

        get("/api/masters") {
            val serviceId = call.request.queryParameters["serviceId"]?.toLongOrNull()
                ?: return@get call.respond(HttpStatusCode.BadRequest, ErrorResponse("serviceId обязателен"))

            val masters = transaction {
                val masterIds = MasterServices
                    .selectAll()
                    .where { MasterServices.serviceId eq serviceId }
                    .map { it[MasterServices.masterId] }

                Masters.selectAll()
                    .where { Masters.id inList masterIds }
                    .map { row ->
                        val mId = row[Masters.id].value
                        val sIds = MasterServices
                            .selectAll()
                            .where { MasterServices.masterId eq mId }
                            .map { it[MasterServices.serviceId] }
                        MasterDto(
                            id = mId,
                            name = row[Masters.name],
                            specialization = row[Masters.specialization],
                            rating = row[Masters.rating],
                            serviceIds = sIds,
                        )
                    }
            }
            call.respond(masters)
        }

        get("/api/slots") {
            val masterId = call.request.queryParameters["masterId"]?.toLongOrNull()
                ?: return@get call.respond(HttpStatusCode.BadRequest, ErrorResponse("masterId обязателен"))
            val dateStr = call.request.queryParameters["date"]
                ?: return@get call.respond(HttpStatusCode.BadRequest, ErrorResponse("date обязателен"))
            val serviceId = call.request.queryParameters["serviceId"]?.toLongOrNull()
                ?: return@get call.respond(HttpStatusCode.BadRequest, ErrorResponse("serviceId обязателен"))

            val date = try {
                LocalDate.parse(dateStr)
            } catch (_: Exception) {
                return@get call.respond(HttpStatusCode.BadRequest, ErrorResponse("Неверный формат даты (yyyy-MM-dd)"))
            }

            if (date.isBefore(LocalDate.now())) {
                return@get call.respond(emptyList<TimeSlotDto>())
            }

            val duration = transaction {
                Services.selectAll()
                    .where { Services.id eq serviceId }
                    .singleOrNull()
                    ?.get(Services.durationMinutes) ?: 60
            }

            val bookedTimes = transaction {
                Appointments.selectAll()
                    .where {
                        (Appointments.masterId eq masterId) and (Appointments.date eq dateStr)
                    }
                    .map { it[Appointments.time] }
                    .toSet()
            }

            val slots = generateTimeSlots(duration, bookedTimes, date)
            call.respond(slots)
        }

        get("/api/appointments") {
            val phone = call.request.queryParameters["phone"]
                ?: return@get call.respond(HttpStatusCode.BadRequest, ErrorResponse("phone обязателен"))

            val appointments = transaction {
                (Appointments innerJoin Services innerJoin Masters)
                    .selectAll()
                    .where { Appointments.clientPhone eq phone }
                    .orderBy(Appointments.date to SortOrder.ASC, Appointments.time to SortOrder.ASC)
                    .map { row ->
                        AppointmentDto(
                            id = row[Appointments.id].value,
                            serviceId = row[Appointments.serviceId],
                            serviceName = row[Services.name],
                            masterId = row[Appointments.masterId],
                            masterName = row[Masters.name],
                            clientName = row[Appointments.clientName],
                            clientPhone = row[Appointments.clientPhone],
                            date = row[Appointments.date],
                            time = row[Appointments.time],
                            price = row[Services.price],
                        )
                    }
            }
            call.respond(appointments)
        }

        post("/api/appointments") {
            val request = call.receive<CreateAppointmentRequest>()

            if (request.clientName.isBlank() || request.clientPhone.isBlank()) {
                return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("Имя и телефон обязательны"))
            }

            val result = transaction {
                val service = Services.selectAll()
                    .where { Services.id eq request.serviceId }
                    .singleOrNull()
                    ?: return@transaction null

                val master = Masters.selectAll()
                    .where { Masters.id eq request.masterId }
                    .singleOrNull()
                    ?: return@transaction null

                val canServe = MasterServices.selectAll()
                    .where {
                        (MasterServices.masterId eq request.masterId) and
                            (MasterServices.serviceId eq request.serviceId)
                    }
                    .count() > 0

                if (!canServe) return@transaction null

                val conflict = Appointments.selectAll()
                    .where {
                        (Appointments.masterId eq request.masterId) and
                            (Appointments.date eq request.date) and
                            (Appointments.time eq request.time)
                    }
                    .count() > 0

                if (conflict) return@transaction "conflict"

                val id = Appointments.insert {
                    it[serviceId] = request.serviceId
                    it[masterId] = request.masterId
                    it[clientName] = request.clientName.trim()
                    it[clientPhone] = request.clientPhone.trim()
                    it[date] = request.date
                    it[time] = request.time
                } get Appointments.id

                AppointmentDto(
                    id = id.value,
                    serviceId = request.serviceId,
                    serviceName = service[Services.name],
                    masterId = request.masterId,
                    masterName = master[Masters.name],
                    clientName = request.clientName.trim(),
                    clientPhone = request.clientPhone.trim(),
                    date = request.date,
                    time = request.time,
                    price = service[Services.price],
                )
            }

            when (result) {
                null -> call.respond(HttpStatusCode.NotFound, ErrorResponse("Услуга или мастер не найдены"))
                "conflict" -> call.respond(HttpStatusCode.Conflict, ErrorResponse("Это время уже занято"))
                else -> call.respond(HttpStatusCode.Created, result)
            }
        }

        delete("/api/appointments/{id}") {
            val id = call.parameters["id"]?.toLongOrNull()
                ?: return@delete call.respond(HttpStatusCode.BadRequest, ErrorResponse("Неверный id"))

            val deleted = transaction {
                Appointments.deleteWhere { Appointments.id eq id } > 0
            }

            if (deleted) {
                call.respond(HttpStatusCode.NoContent)
            } else {
                call.respond(HttpStatusCode.NotFound, ErrorResponse("Запись не найдена"))
            }
        }
    }
}

private fun generateTimeSlots(
    durationMinutes: Int,
    bookedTimes: Set<String>,
    date: LocalDate,
): List<TimeSlotDto> {
    val formatter = DateTimeFormatter.ofPattern("HH:mm")
    val slots = mutableListOf<TimeSlotDto>()
    var current = WORK_START
    val now = LocalTime.now()
    val isToday = date == LocalDate.now()

    while (current.plusMinutes(durationMinutes.toLong()) <= WORK_END) {
        val timeStr = current.format(formatter)
        val available = timeStr !in bookedTimes && !(isToday && current.isBefore(now.plusMinutes(30)))
        slots.add(TimeSlotDto(time = timeStr, available = available))
        current = current.plusMinutes(SLOT_INTERVAL_MINUTES.toLong())
    }

    return slots
}
