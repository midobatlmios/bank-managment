package com.bank.management.auth.staff;

/**
 * Answer of {@code POST /api/staff}. The temporary password appears here <b>once</b>: only its
 * BCrypt hash is stored, so nobody can show it again. The admin hands it to the new colleague,
 * who must replace it at the first login.
 */
public record CreateStaffResponse(StaffUserView user, String temporaryPassword) {

    @Override
    public String toString() {
        return "CreateStaffResponse[userId=" + user.id() + ", temporaryPassword=<hidden>]";
    }
}
