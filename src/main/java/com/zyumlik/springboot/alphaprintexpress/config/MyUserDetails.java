package com.zyumlik.springboot.alphaprintexpress.config;

import com.zyumlik.springboot.alphaprintexpress.model.MyUser;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

import java.util.Arrays;
import java.util.UUID;
import java.util.Collection;

public class MyUserDetails implements UserDetails {
    private final int accountId;
    private final UUID accountInstanceUuid;
    private final String username;
    private final String password;
    private final Collection<SimpleGrantedAuthority> authorities;

    public MyUserDetails(MyUser user){
        this.accountId = user.getId();
        this.accountInstanceUuid = user.getAccountInstanceUuid();
        this.username = user.getName();
        this.password = user.getPassword();
        this.authorities = user.getRoles() == null ? java.util.List.of() :
                Arrays.stream(user.getRoles().split(",")).filter(role -> !role.isEmpty())
                        .map(SimpleGrantedAuthority::new).toList();

    }

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return authorities;
    }

    @Override
    public String getPassword() {
        return password;
    }

    @Override
    public String getUsername() {
        return username;
    }

    public UUID getAccountInstanceUuid() { return accountInstanceUuid; }

    public int getAccountId() { return accountId; }

    @Override
    public boolean isAccountNonExpired() {
        return true;
    }

    @Override
    public boolean isAccountNonLocked() {
        return true;
    }

    @Override
    public boolean isCredentialsNonExpired() {
        return true;
    }

    @Override
    public boolean isEnabled() {
        return true;
    }
}
