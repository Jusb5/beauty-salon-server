package com.example.sk.server

import org.jetbrains.exposed.dao.id.LongIdTable
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SchemaUtils
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction

object Services : LongIdTable("services") {
    val name = varchar("name", 255)
    val description = text("description")
    val durationMinutes = integer("duration_minutes")
    val price = integer("price")
}

object Masters : LongIdTable("masters") {
    val name = varchar("name", 255)
    val specialization = varchar("specialization", 255)
    val rating = double("rating")
}

object MasterServices : LongIdTable("master_services") {
    val masterId = long("master_id").references(Masters.id)
    val serviceId = long("service_id").references(Services.id)
}

object Appointments : LongIdTable("appointments") {
    val serviceId = long("service_id").references(Services.id)
    val masterId = long("master_id").references(Masters.id)
    val clientName = varchar("client_name", 255)
    val clientPhone = varchar("client_phone", 50)
    val date = varchar("date", 10)
    val time = varchar("time", 5)
}

object Users : LongIdTable("users") {
    val name = varchar("name", 255)
    val phone = varchar("phone", 50).uniqueIndex()
    val passwordHash = varchar("password_hash", 64)
}

fun initDatabase() {
    Database.connect("jdbc:h2:file:./data/salon;DB_CLOSE_DELAY=-1", driver = "org.h2.Driver")
    transaction {
        SchemaUtils.create(Services, Masters, MasterServices, Appointments, Users)
        if (Services.selectAll().empty()) {
            seedData()
        }
    }
}

private data class ServiceSeed(
    val name: String,
    val description: String,
    val durationMinutes: Int,
    val price: Int,
)

private data class MasterSeed(
    val name: String,
    val specialization: String,
    val rating: Double,
    val serviceIndexes: List<Int>,
)

private fun seedData() {
    val services = listOf(
        ServiceSeed("Стрижка женская", "Модельная стрижка с укладкой", 60, 2500),
        ServiceSeed("Стрижка мужская", "Классическая или модельная стрижка", 45, 1500),
        ServiceSeed("Окрашивание", "Полное окрашивание волос", 120, 4500),
        ServiceSeed("Маникюр", "Классический маникюр с покрытием", 90, 2000),
        ServiceSeed("Педикюр", "Аппаратный педикюр", 90, 2500),
        ServiceSeed("Укладка", "Вечерняя или свадебная укладка", 60, 1800),
    )

    val serviceIds = services.map { s ->
        Services.insert {
            it[Services.name] = s.name
            it[description] = s.description
            it[durationMinutes] = s.durationMinutes
            it[Services.price] = s.price
        } get Services.id
    }

    val masters = listOf(
        MasterSeed("Анна Петрова", "Парикмахер-стилист", 4.9, listOf(0, 1, 2, 5)),
        MasterSeed("Мария Иванова", "Колорист", 4.8, listOf(0, 2, 5)),
        MasterSeed("Елена Сидорова", "Мастер маникюра", 4.7, listOf(3, 4)),
        MasterSeed("Ольга Козлова", "Универсальный мастер", 4.6, listOf(0, 1, 3, 5)),
        MasterSeed("Дарья Смирнова", "Парикмахер", 4.9, listOf(1, 2, 5)),
    )

    masters.forEach { m ->
        val insertedMasterId = Masters.insert {
            it[Masters.name] = m.name
            it[specialization] = m.specialization
            it[Masters.rating] = m.rating
        } get Masters.id

        m.serviceIndexes.forEach { index ->
            MasterServices.insert {
                it[MasterServices.masterId] = insertedMasterId.value
                it[MasterServices.serviceId] = serviceIds[index].value
            }
        }
    }
}
