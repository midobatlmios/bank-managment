package com.bank.management.auth.staff;

import com.bank.management.auth.user.KycStatus;
import com.bank.management.auth.user.Role;
import com.bank.management.auth.user.User;
import com.bank.management.auth.user.UserStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * Staff user search: one query per page, each filter switched off when its value is null.
 *
 * <p>{@code :pattern} is built by the service as {@code %text%} with {@code %} and {@code _}
 * escaped, so a search for "50%" means the characters "50%", not "50 followed by anything".
 * The escape character is {@code !}, not the usual backslash: MySQL reads a backslash inside a
 * string literal as an escape of its own, which would break the SQL.
 * Email and names are compared in lower case.
 */
public interface UserSearchRepository extends Repository<User, Long> {
    char ESCAPE = '!';

    String FILTER = " from User u"
            + " where (:pattern is null"
            + "        or lower(u.email) like :pattern escape '!'"
            + "        or lower(u.firstName) like :pattern escape '!'"
            + "        or lower(u.lastName) like :pattern escape '!'"
            + "        or u.phone like :pattern escape '!')"
            + " and (:role is null or u.role = :role)"
            + " and (:status is null or u.status = :status)"
            + " and (:kycStatus is null or u.kycStatus = :kycStatus)";

    String RESULT = "select new com.bank.management.auth.staff.UserSearchResult("
            + " u.id, u.email, u.firstName, u.lastName, u.phone, u.role, u.status, u.kycStatus, u.createdAt)";

    @Query(value = RESULT + FILTER, countQuery = "select count(u)" + FILTER)
    Page<UserSearchResult> search(
            @Param("pattern") String pattern,
            @Param("role") Role role,
            @Param("status") UserStatus status,
            @Param("kycStatus") KycStatus kycStatus,
            Pageable pageable);
}
