package devlogs_api.service;

import devlogs_api.dto.CreateUserRequest;
import devlogs_api.dto.UserResponse;
import devlogs_api.model.Role;
import devlogs_api.model.User;
import devlogs_api.repository.UserRepository;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import devlogs_api.dto.UpdateUserRoleRequest;
import org.springframework.transaction.annotation.Transactional;
import devlogs_api.dto.UpdateUserRequest;

import java.util.Locale;

@Service
@RequiredArgsConstructor
public class UserService {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    public UserResponse createUser(
            CreateUserRequest request,
            Authentication authentication
    ) {
        boolean isSuperadmin = authentication.getAuthorities()
                .stream()
                .anyMatch(a -> a.getAuthority().equals("ROLE_SUPERADMIN"));

        if (!isSuperadmin &&
                (request.role() == Role.ADMIN ||
                        request.role() == Role.SUPERADMIN)) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "You cannot assign this role"
            );
        }

        String email = request.email().trim()
                .toLowerCase(Locale.ROOT);

        if (userRepository.existsByEmail(email)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Email already exists"
            );
        }


        User user = User.builder()
                .email(email)
                .firstName(request.firstName().trim())
                .lastName(request.lastName().trim())
                .passwordHash(
                        passwordEncoder.encode(request.password())
                )
                .role(request.role())
                .enabled(true)
                .build();


        return UserResponse.from(userRepository.save(user));
    }

    public Page<UserResponse> getAllUsers(Pageable pageable) {
        return userRepository.findAll(pageable)
                .map(UserResponse::from);
    }

    @Transactional
    public UserResponse updateUserRole(
            Long id,
            UpdateUserRoleRequest request,
            Authentication authentication
    ) {
        User target = userRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "User not found"
                ));

        String currentEmail = authentication.getName();

        // Nu permitem schimbarea propriului rol
        if (target.getEmail().equalsIgnoreCase(currentEmail)) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "You cannot change your own role"
            );
        }

        boolean isSuperadmin = authentication.getAuthorities()
                .stream()
                .anyMatch(a -> a.getAuthority().equals("ROLE_SUPERADMIN"));

        // ADMIN poate gestiona doar VIEWER si CONTENT_MANAGER
        if (!isSuperadmin) {
            boolean protectedTarget =
                    target.getRole() == Role.SUPERADMIN ||
                            target.getRole() == Role.ADMIN;

            boolean protectedRole =
                    request.role() == Role.SUPERADMIN ||
                            request.role() == Role.ADMIN;

            if (protectedTarget || protectedRole) {
                throw new ResponseStatusException(
                        HttpStatus.FORBIDDEN,
                        "You cannot modify this role"
                );
            }
        }

        // Nu permitem retrogradarea ultimului Superadmin activ
        if (target.getRole() == Role.SUPERADMIN &&
                target.isEnabled() &&
                request.role() != Role.SUPERADMIN &&
                userRepository.countByRoleAndEnabledTrue(
                        Role.SUPERADMIN
                ) <= 1) {

            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Cannot demote the last active Superadmin"
            );
        }

        target.setRole(request.role());

        return UserResponse.from(userRepository.save(target));
    }

    @Transactional
    public UserResponse updateUser(
            Long id,
            UpdateUserRequest request,
            Authentication authentication
    ) {
        User target = userRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "User not found"
                ));

        boolean isSuperadmin = authentication.getAuthorities()
                .stream()
                .anyMatch(a ->
                        a.getAuthority().equals("ROLE_SUPERADMIN")
                );

        boolean isOwnAccount = target.getEmail()
                .equalsIgnoreCase(authentication.getName());

        // ADMIN cannot edit ADMIN or SUPERADMIN accounts.
        if (!isSuperadmin &&
                (target.getRole() == Role.ADMIN ||
                        target.getRole() == Role.SUPERADMIN)) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "You cannot edit this user"
            );
        }

        // Validate role changes.
        if (target.getRole() != request.role()) {
            if (isOwnAccount) {
                throw new ResponseStatusException(
                        HttpStatus.FORBIDDEN,
                        "You cannot change your own role"
                );
            }

            if (!isSuperadmin &&
                    (request.role() == Role.ADMIN ||
                            request.role() == Role.SUPERADMIN)) {
                throw new ResponseStatusException(
                        HttpStatus.FORBIDDEN,
                        "You cannot assign this role"
                );
            }

            if (target.getRole() == Role.SUPERADMIN &&
                    target.isEnabled() &&
                    userRepository.countByRoleAndEnabledTrue(
                            Role.SUPERADMIN
                    ) <= 1) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Cannot demote the last active Superadmin"
                );
            }

            target.setRole(request.role());
        }

        String email = request.email()
                .trim()
                .toLowerCase(Locale.ROOT);

        // Changing your own login email requires reauthentication.
        // We leave that workflow for later.
        if (isOwnAccount &&
                !target.getEmail().equals(email)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Cannot change your own login email"
            );
        }

        if (!target.getEmail().equals(email) &&
                userRepository.existsByEmail(email)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Email already exists"
            );
        }

        target.setFirstName(request.firstName().trim());
        target.setLastName(request.lastName().trim());
        target.setEmail(email);

        if (request.password() != null) {
            target.setPasswordHash(
                    passwordEncoder.encode(request.password())
            );
        }

        return UserResponse.from(userRepository.save(target));
    }


}