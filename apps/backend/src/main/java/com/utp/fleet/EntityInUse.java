package com.utp.fleet;

import java.util.UUID;

/** Implemented by modules that keep data about an entity which has to be erased before the entity can be deleted. */
public interface EntityInUse {

    boolean hasData(UUID entityId);
}
