package com.pages.model;

import com.pages.enums.VipStatus;
import com.pages.util.LogEntity;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "vip_membership")
@Getter
@Setter
@NoArgsConstructor
public class VipMembership extends LogEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(
            name = "user_id",
            nullable = false,
            unique = true
    )
    private AppUser user;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private VipStatus status = VipStatus.ACTIVE;

}
