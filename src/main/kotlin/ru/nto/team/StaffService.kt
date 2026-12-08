package ru.nto.team

import org.springframework.http.ResponseEntity
import org.springframework.stereotype.Service

@Service
class StaffService (private val staffRepository: StaffRepository) {
    fun profile(code: String): ResponseEntity<ProfileDto?> {
        val staff = authenticate(code)
        val response = ProfileDto(staff.fullName)
        return ResponseEntity.ok().body(response)
    }


    fun authenticate(code: String): Staff {
        val codePattern = Regex("[A-Za-z0-9]{4}")

        if (!codePattern.matches(code)) {
            throw ApiException(400, "Invalid code format")
        }

        return staffRepository.findByCode(code)
            ?: throw ApiException(401, "Unauthorized")
    }
}
