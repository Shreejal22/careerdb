package com.careerdb.role;

import org.springframework.data.domain.Sort;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping({"/api/roles", "/roles"})
public class RoleController {

    private final RoleCanonicalRepository roleRepository;

    public RoleController(RoleCanonicalRepository roleRepository) {
        this.roleRepository = roleRepository;
    }

    @GetMapping
    public List<RoleCanonical> getAllRoles() {
        return roleRepository.findAll(Sort.by("family", "level", "name"));
    }
}
