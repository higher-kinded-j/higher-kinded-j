package com.example.company;

import java.util.List;

public record Company(String name, Address headOffice, List<Department> departments) {}
