package com.landy.core.translation.domain.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "translation_admission_lock")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class TranslationAdmissionLock {

    public static final short SINGLETON_ID = 1;

    @Id
    @Column(name = "id")
    private Short id;
}
