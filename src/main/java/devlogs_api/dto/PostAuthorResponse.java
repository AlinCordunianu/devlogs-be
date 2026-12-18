
package devlogs_api.dto;

import devlogs_api.model.User;

public record PostAuthorResponse(
        Long id,
        String firstName,
        String lastName
) {
    public static PostAuthorResponse from(User user) {
        if (user == null) {
            return null;
        }

        return new PostAuthorResponse(
                user.getId(),
                user.getFirstName(),
                user.getLastName()
        );
    }
}
