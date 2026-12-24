package com.utp.spike.geofencing.internal;

import com.utp.spike.geofencing.GeofenceView;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingConstants;

@Mapper(componentModel = MappingConstants.ComponentModel.SPRING)
interface GeofenceMapper {

    @Mapping(target = "latitude", source = "center.y")
    @Mapping(target = "longitude", source = "center.x")
    GeofenceView toView(Geofence geofence);
}
