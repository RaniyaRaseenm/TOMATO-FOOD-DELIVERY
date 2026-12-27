package com.tomato.auth;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link AdminBootstrapRunner}.
 */
@ExtendWith(MockitoExtension.class)
class AdminBootstrapRunnerTest {

    @Mock
    private UserRepository userRepository;

    private final PasswordEncoder passwordEncoder = new BCryptPasswordEncoder(4);

    @Test
    void createsAdminAccountWhenMissing() {
        when(userRepository.existsByEmailIgnoreCase("admin@tomato.local")).thenReturn(false);
        AdminBootstrapRunner runner = new AdminBootstrapRunner(
                userRepository, passwordEncoder, "ADMIN@tomato.local", "AdminPass123!", "Tomato Admin");

        runner.run(new DefaultApplicationArguments());

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(captor.capture());
        assertThat(captor.getValue().getEmail()).isEqualTo("admin@tomato.local");
        assertThat(captor.getValue().getRole()).isEqualTo(UserRole.ADMIN);
        assertThat(passwordEncoder.matches("AdminPass123!", captor.getValue().getPasswordHash())).isTrue();
    }

    @Test
    void skipsWhenAdminAccountAlreadyExists() {
        when(userRepository.existsByEmailIgnoreCase("admin@tomato.local")).thenReturn(true);
        AdminBootstrapRunner runner = new AdminBootstrapRunner(
                userRepository, passwordEncoder, "admin@tomato.local", "AdminPass123!", "Tomato Admin");

        runner.run(new DefaultApplicationArguments());

        verify(userRepository, never()).save(any(User.class));
    }

    @Test
    void rejectsPasswordShorterThan8Characters() {
        AdminBootstrapRunner runner = new AdminBootstrapRunner(
                userRepository, passwordEncoder, "admin@tomato.local", "short", "Tomato Admin");

        assertThatThrownBy(() -> runner.run(new DefaultApplicationArguments()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("at least 8 characters");
    }

    @Test
    void doesNotOverwriteExistingNonAdminAccountWithSameEmail() {
        when(userRepository.existsByEmailIgnoreCase("existing@tomato.local")).thenReturn(true);
        AdminBootstrapRunner runner = new AdminBootstrapRunner(
                userRepository, passwordEncoder, "existing@tomato.local", "AdminPass123!", "Tomato Admin");

        runner.run(new DefaultApplicationArguments());

        verify(userRepository, never()).save(any(User.class));
    }
}

