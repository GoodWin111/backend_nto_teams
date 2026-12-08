package ru.nto.team

import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.ResolverStyle


@Service
class RequestService(
    private val staffRepository: StaffRepository,
    private val passRequestRepository: PassRequestRepository,
    private val staffService: StaffService,
    private val clock: java.time.Clock) {


    fun list(code: String, status: String?): Any {
        val staff = staffService.authenticate(code)

        if (status != null && RequestStatus.values().none { it.name == status }) {
            throw ApiException(400, "Invalid status")
        }

        val requestList = passRequestRepository.findAllByHostId(staff.id)
            ?: throw ApiException(404, "Request not found")

        val responseList = arrayListOf<RequestListDto>()

        if (requestList.isNullOrEmpty()) {
            return arrayListOf<RequestListDto>()
        } else {
            if (status in arrayOf("PENDING", "APPROVED", "REJECTED", "CANCELLED")) {
                for (pass in requestList) {
                    if (pass.status.toString() == status) {
                        val requestListDto =
                            RequestListDto(pass.id, pass.fullName, pass.validFrom, pass.validTo, pass.status)
                        responseList.add(requestListDto)
                    }
                }
            } else {
                if (status == null) {
                    for (pass in requestList) {
                        val requestListDto =
                            RequestListDto(pass.id, pass.fullName, pass.validFrom, pass.validTo, pass.status)
                        responseList.add(requestListDto)

                    }
                } else {
                    throw ApiException(400, "Invalid status")
                }
            }
        }

        responseList.sortWith(compareBy<RequestListDto> { it.validFrom }.thenBy { it.id })

        return ResponseEntity.ok().body(responseList)
    }



    fun details(code: String, id: Long): ResponseEntity<RequestDetailsDto?> {
        val staff = staffService.authenticate(code)

        val passRequest: PassRequest = passRequestRepository.findByIdAndHostId(id, staff.id)
            ?: throw ApiException(404, "Request not found")

        val response = RequestDetailsDto(
            passRequest.id,
            passRequest.fullName,
            passRequest.phone,
            passRequest.organization,
            passRequest.purpose,
            passRequest.validFrom,
            passRequest.validTo,
            passRequest.status,
            passRequest.comment,
            passRequest.createdAt,
            passRequest.updatedAt
        )

        return ResponseEntity.ok().body(response)
    }



    private val dateFormat = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss").withResolverStyle(ResolverStyle.STRICT)

    private fun parseDate(raw: String?): LocalDateTime? {
        val text = raw?.trim() ?: return null
        if (text.length != 19) return null

        return try {
            LocalDateTime.parse(text, dateFormat)
        } catch (_: DateTimeParseException) {
            null
        }
    }


    @Transactional
    fun create(code: String, body: CreateRequestBody): ResponseEntity<RequestDetailsDto> {
        val now = LocalDateTime.ofInstant(clock.instant(), java.time.ZoneId.of("Europe/Moscow"))

        val staff = staffService.authenticate(code)

        val fullName = body.fullName?.trim().orEmpty()
        val phone = body.phone?.trim().orEmpty()
        val organization = body.organization?.trim()?.takeIf { it.isNotEmpty() }
        val purpose = body.purpose?.trim().orEmpty()
        val validFrom = parseDate(body.validFrom)
        val validTo = parseDate(body.validTo)

        val errors = mutableMapOf<String, String>()

        if (fullName.length !in 5..150) {
            errors["fullName"] = "Укажите ФИО длиной от 5 до 150 символов"
        }
        if (!Regex("""\+7[0-9]{10}""").matches(phone)) {
            errors["phone"] = "Введите +7 и десять цифр"
        }
        if (organization != null && organization.length > 150) {
            errors["organization"] = "Название организации должно быть не длиннее 150 символов"
        }
        if (purpose.length !in 5..200) {
            errors["purpose"] = "Укажите цель визита длиной от 5 до 200 символов"
        }
        if (validFrom == null || validFrom.isBefore(now)) {
            errors["validFrom"] = "Укажите корректные дату и время начала не раньше текущего момента"
        }
        if (validTo == null) {
            errors["validTo"] = "Укажите корректные дату и время окончания"
        } else if (validFrom != null &&
            (!validTo.isAfter(validFrom) || validTo.toLocalDate() != validFrom.toLocalDate())
        ) {
            errors["validTo"] = "Визит должен закончиться после начала в тот же день"
        }

        if (errors.isNotEmpty()) throw FieldValidationException(errors)


        val start = requireNotNull(validFrom)
        val end = requireNotNull(validTo)
        val duplicate = passRequestRepository.findAllByHostId(staff.id).orEmpty().any { other ->
            other.phone == phone &&
                    (other.status == RequestStatus.PENDING || other.status == RequestStatus.APPROVED) &&
                    start.isBefore(other.validTo) &&
                    other.validFrom.isBefore(end)
        }

        if (duplicate) throw ApiException(409, "Duplicate request")

        val timestamp = now.withNano(0)
        val saved = passRequestRepository.save(
            PassRequest(
                host = staff,
                fullName = fullName,
                phone = phone,
                organization = organization,
                purpose = purpose,
                validFrom = start,
                validTo = end,
                status = RequestStatus.PENDING,
                comment = null,
                createdAt = timestamp,
                updatedAt = timestamp
            )
        )


        return ResponseEntity.status(HttpStatus.CREATED).body(
            RequestDetailsDto(
            id = saved.id,
            fullName = saved.fullName,
            phone = saved.phone,
            organization = saved.organization,
            purpose = saved.purpose,
            validFrom = saved.validFrom,
            validTo = saved.validTo,
            status = saved.status,
            comment = saved.comment,
            createdAt = saved.createdAt,
            updatedAt = saved.updatedAt
            )
        )
    }


    @Transactional
    fun cancel(code: String, id: Long): ResponseEntity<RequestDetailsDto?> {
        val staff = staffService.authenticate(code)

        val passRequest: PassRequest = passRequestRepository.findByIdAndHostId(id, staff.id)
            ?: throw ApiException(404, "Request not found")

        if (passRequest.status == RequestStatus.PENDING) {
            passRequest.status = RequestStatus.CANCELLED
            passRequest.updatedAt = LocalDateTime.ofInstant(clock.instant(), java.time.ZoneId.of("Europe/Moscow")).withNano(0)
            passRequestRepository.save<PassRequest>(passRequest)

            val response = RequestDetailsDto(
                passRequest.id,
                passRequest.fullName,
                passRequest.phone,
                passRequest.organization,
                passRequest.purpose,
                passRequest.validFrom,
                passRequest.validTo,
                passRequest.status,
                passRequest.comment,
                passRequest.createdAt,
                passRequest.updatedAt
            )

            return ResponseEntity.ok().body(response)
        } else {
            throw ApiException(409, "Invalid status transition")
        }
    }


    @Transactional
    fun decide(id: Long, body: DecisionBody): ResponseEntity<RequestDetailsDto?> {
        val passRequest: PassRequest = passRequestRepository.findById(id)
            .orElseThrow {ApiException(404, "Request not found")}

        val errors = mutableMapOf<String, String>()

        val targetStatus = when (body.status?.trim()) {
            "APPROVED" -> RequestStatus.APPROVED
            "REJECTED" -> RequestStatus.REJECTED
            else -> {
                errors["status"] = "Допустимы только APPROVED и REJECTED"
                null
            }
        }

        val comment = body.comment?.trim()
        if (targetStatus == RequestStatus.REJECTED &&
            (comment.isNullOrEmpty() || comment.codePointCount(0, comment.length) > 500)
        ) {
            errors["comment"] = "Укажите причину отклонения длиной от 1 до 500 символов"
        }

        if (errors.isNotEmpty()) {
            throw FieldValidationException(errors)
        }

        if (passRequest.status != RequestStatus.PENDING) {
            throw ApiException(409, "Invalid status transition")
        }

        passRequest.status = requireNotNull(targetStatus)
        passRequest.comment = if (targetStatus == RequestStatus.REJECTED) comment else null
        passRequest.updatedAt = LocalDateTime.ofInstant(
            clock.instant(),
            java.time.ZoneId.of("Europe/Moscow")
        ).withNano(0)

        val response = RequestDetailsDto(
            passRequest.id,
            passRequest.fullName,
            passRequest.phone,
            passRequest.organization,
            passRequest.purpose,
            passRequest.validFrom,
            passRequest.validTo,
            passRequest.status,
            passRequest.comment,
            passRequest.createdAt,
            passRequest.updatedAt
        )

        return ResponseEntity.ok().body(response)

    }
}
