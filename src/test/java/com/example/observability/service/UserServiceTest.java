package com.example.observability.service;

import com.example.observability.dto.UserRequest;
import com.example.observability.dto.UserResponse;
import com.example.observability.entity.User;
import com.example.observability.exception.DuplicateEmailException;
import com.example.observability.exception.UserNotFoundException;
import com.example.observability.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UserServiceTest {

    @Mock
    private UserRepository userRepository;

    private UserService userService;

    @BeforeEach
    void setUp() {
        userService = new UserService(userRepository);
    }

    @Test
    void createsUserAndReturnsSavedUser() {
        when(userRepository.existsByEmail("harshil@example.com")).thenReturn(false);
        when(userRepository.save(any(User.class))).thenAnswer(invocation -> {
            User saved = invocation.getArgument(0);
            saved.setId(42L);
            return saved;
        });

        UserResponse response = userService.createUser(
                new UserRequest("Harshil", "harshil@example.com"));

        assertEquals(42L, response.getId());
        assertEquals("Harshil", response.getName());
        assertEquals("harshil@example.com", response.getEmail());
    }

    @Test
    void rejectsDuplicateEmailWithoutSaving() {
        when(userRepository.existsByEmail("harshil@example.com")).thenReturn(true);

        assertThrows(DuplicateEmailException.class, () -> userService.createUser(
                new UserRequest("Harshil", "harshil@example.com")));

        verify(userRepository, never()).save(any(User.class));
    }

    @Test
    void returnsExistingUser() {
        when(userRepository.findById(42L))
                .thenReturn(Optional.of(new User(42L, "Harshil", "harshil@example.com")));

        UserResponse response = userService.getUser(42L);

        assertEquals(42L, response.getId());
        assertEquals("Harshil", response.getName());
    }

    @Test
    void reportsMissingUser() {
        when(userRepository.findById(999L)).thenReturn(Optional.empty());

        assertThrows(UserNotFoundException.class, () -> userService.getUser(999L));
    }

    @Test
    void deletesExistingUser() {
        User user = new User(42L, "Harshil", "harshil@example.com");
        when(userRepository.findById(42L)).thenReturn(Optional.of(user));

        userService.deleteUser(42L);

        verify(userRepository).delete(user);
    }

    @Test
    void doesNotDeleteMissingUser() {
        when(userRepository.findById(999L)).thenReturn(Optional.empty());

        assertThrows(UserNotFoundException.class, () -> userService.deleteUser(999L));

        verify(userRepository, never()).delete(any(User.class));
    }
}
