package com.mhj.saas.mappers;

import com.mhj.saas.entities.User;
import com.mhj.saas.requests.UserRequest;
import com.mhj.saas.responses.UserResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class UserMapper {
    public User toEntity(final UserRequest request) {
        return User.builder()
                   .username(request.getUsername())
                   .email(request.getEmail())
                   .password(request.getPassword())
                   .role(request.getRole())
                   .firstName(request.getFirstName())
                   .lastName(request.getLastName())
                   .build();
    }

    public UserResponse toResponse(final User user) {
        return UserResponse.builder()
                .id(user.getId())
                   .username(user.getUsername())
                   .email(user.getEmail())
                   .password(user.getPassword())
                   .role(user.getRole())
                   .firstName(user.getFirstName())
                   .lastName(user.getLastName())
                   .build();
    }
}
