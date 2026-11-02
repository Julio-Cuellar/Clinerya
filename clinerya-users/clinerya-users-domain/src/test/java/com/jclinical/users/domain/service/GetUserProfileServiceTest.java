package com.jclinical.users.domain.service;

import com.jclinical.users.domain.model.User;
import com.jclinical.users.domain.ports.in.GetUserProfileUseCase.UserProfileSnapshot;
import com.jclinical.users.domain.ports.out.UserRepositoryPort;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class GetUserProfileServiceTest {

    @Mock
    private UserRepositoryPort userRepository;

    @InjectMocks
    private GetUserProfileService service;

    @Test
    void returnsOnlyPublicProfileFields() {
        UUID userId = UUID.randomUUID();
        User user = User.builder()
                .id(userId)
                .email("ana@clinerya.test")
                .fullName("Ana Perez")
                .passwordHash("hash-secreto")
                .build();
        when(userRepository.findById(userId)).thenReturn(Optional.of(user));

        Optional<UserProfileSnapshot> profile = service.getById(userId);

        assertTrue(profile.isPresent());
        assertEquals(new UserProfileSnapshot(userId, "Ana Perez", "ana@clinerya.test"), profile.get());
    }

    @Test
    void returnsEmptyWhenUserDoesNotExist() {
        UUID userId = UUID.randomUUID();
        when(userRepository.findById(userId)).thenReturn(Optional.empty());

        assertTrue(service.getById(userId).isEmpty());
    }
}
