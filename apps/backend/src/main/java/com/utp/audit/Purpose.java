package com.utp.audit;

/** Why a member looks at where something has been. A fixed list, so that nothing personal ends up in the audit log. */
public enum Purpose {
    OPERATIONS, INCIDENT, CUSTOMER_QUERY, DRIVER_CONDUCT, PRIVACY_REQUEST
}
