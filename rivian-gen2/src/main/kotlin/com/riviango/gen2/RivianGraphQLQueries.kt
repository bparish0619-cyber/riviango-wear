package com.riviango.gen2

/**
 * Updated Rivian GraphQL queries, mutations, and subscriptions supporting
 * Gen 1 R1, Gen 2 (2025+) R1T/R1S, and R2.
 *
 * Key additions over RivianGo Wear v1.0.0 (`WearRivianGraphQLQueries`):
 * 1. Fetches `vehicle.model`, `vehicle.modelYear`, `vas.vasVehicleId`, and
 *    `vehicle.vehicleState.supportedFeatures { name status }` so Gen 2 / R2 BLE
 *    scanning and Parallax `PVS_*_CMD` command routing work automatically.
 * 2. Adds `SendRemoteCommand` (`sendParallaxPayload`) and `vehicleCommandStatePx`
 *    subscription for Gen 2 / R2 signed commands.
 * 3. Adds R2 & Gen 2 telemetry fields (`windowRearClosed`, `closureTonneauClosed`,
 *    `chargePortState`, `petModeStatus`, `defrostDefogStatus`, seat/wheel heat &
 *    vent levels, and tire pressures) so the Wear Seats & Closures screens reflect
 *    real vehicle state instead of resetting to 0.
 * 4. Adds `DriversAndKeys` and `DisenrollPhone` for clean key lifecycle management.
 */
object RivianGraphQLQueries {

    const val GRAPHQL_GATEWAY_URL = "https://rivian.com/api/gql/gateway/graphql"
    const val GRAPHQL_WEBSOCKET_URL = "wss://api.rivian.com/gql-consumer-subscriptions/graphql"

    /**
     * Fetches vehicles, model/year, VAS BLE UUID + vehicle public key, supported features,
     * and enrolled watch/phone keys in a single request.
     */
    const val VEHICLES_AND_ENROLLMENTS_QUERY = """
        query getUserInfo {
          currentUser {
            id
            vehicles {
              id
              vin
              name
              vas {
                vasVehicleId
                vehiclePublicKey
              }
              vehicle {
                id
                model
                modelYear
                vehicleState {
                  supportedFeatures {
                    name
                    status
                  }
                }
              }
            }
            enrolledPhones {
              vas {
                vasPhoneId
                publicKey
              }
              enrolled {
                deviceType
                deviceName
                vehicleId
                identityId
              }
            }
          }
        }
    """

    /**
     * Expanded vehicle state query covering Gen 1, Gen 2 R1T/R1S, and R2 sensors.
     */
    const val GET_VEHICLE_STATE_QUERY = """
        query GetVehicleState(${'$'}vehicleID: String!) {
          vehicleState(id: ${'$'}vehicleID) {
            powerState { timeStamp value }
            batteryLevel { timeStamp value }
            batteryLimit { timeStamp value }
            distanceToEmpty { timeStamp value }
            vehicleMileage { timeStamp value }
            chargerState { timeStamp value }
            chargerStatus { timeStamp value }
            timeToEndOfCharge { timeStamp value }
            chargePortState { timeStamp value }
            cabinClimateInteriorTemperature { timeStamp value }
            cabinClimateDriverTemperature { timeStamp value }
            cabinPreconditioningStatus { timeStamp value }
            defrostDefogStatus { timeStamp value }
            petModeStatus { timeStamp value }
            petModeTemperatureStatus { timeStamp value }
            seatFrontLeftHeat { timeStamp value }
            seatFrontRightHeat { timeStamp value }
            seatFrontLeftVent { timeStamp value }
            seatFrontRightVent { timeStamp value }
            seatRearLeftHeat { timeStamp value }
            seatRearRightHeat { timeStamp value }
            seatThirdRowLeftHeat { timeStamp value }
            seatThirdRowRightHeat { timeStamp value }
            steeringWheelHeat { timeStamp value }
            doorFrontLeftLocked { timeStamp value }
            doorFrontRightLocked { timeStamp value }
            doorRearLeftLocked { timeStamp value }
            doorRearRightLocked { timeStamp value }
            doorFrontLeftClosed { timeStamp value }
            doorFrontRightClosed { timeStamp value }
            doorRearLeftClosed { timeStamp value }
            doorRearRightClosed { timeStamp value }
            closureFrunkClosed { timeStamp value }
            closureFrunkLocked { timeStamp value }
            closureLiftgateClosed { timeStamp value }
            closureLiftgateLocked { timeStamp value }
            closureTailgateClosed { timeStamp value }
            closureTailgateLocked { timeStamp value }
            closureSideBinLeftClosed { timeStamp value }
            closureSideBinRightClosed { timeStamp value }
            closureTonneauClosed { timeStamp value }
            windowFrontLeftClosed { timeStamp value }
            windowFrontRightClosed { timeStamp value }
            windowRearLeftClosed { timeStamp value }
            windowRearRightClosed { timeStamp value }
            tirePressureStatusFrontLeft { timeStamp value }
            tirePressureStatusFrontRight { timeStamp value }
            tirePressureStatusRearLeft { timeStamp value }
            tirePressureStatusRearRight { timeStamp value }
            gnssLocation { latitude longitude timeStamp }
            otaCurrentVersion { timeStamp value }
            otaAvailableVersion { timeStamp value }
            otaStatus { timeStamp value }
            cloudConnection { lastSync isOnline }
          }
        }
    """

    /**
     * Minimal fallback query containing only universal core fields in case Rivian removes
     * or restricts a peripheral field on newer R2/Gen 2 firmware.
     */
    const val MINIMAL_VEHICLE_STATE_QUERY = """
        query GetVehicleState(${'$'}vehicleID: String!) {
          vehicleState(id: ${'$'}vehicleID) {
            powerState { timeStamp value }
            batteryLevel { timeStamp value }
            batteryLimit { timeStamp value }
            distanceToEmpty { timeStamp value }
            chargerState { timeStamp value }
            cabinClimateInteriorTemperature { timeStamp value }
            cabinClimateDriverTemperature { timeStamp value }
            cabinPreconditioningStatus { timeStamp value }
            doorFrontLeftLocked { timeStamp value }
            doorFrontRightLocked { timeStamp value }
            cloudConnection { lastSync isOnline }
          }
        }
    """

    /**
     * Gen 2 / R2 signed Parallax remote command mutation (`SendRemoteCommand`).
     */
    const val SEND_PARALLAX_COMMAND_MUTATION =
        "mutation SendRemoteCommand(\$vehicleId: String!, \$model: String!, \$parallaxPayloadB64: String!) { " +
            "sendParallaxPayload(payload: \$parallaxPayloadB64, meta: { " +
            "vehicleId: \$vehicleId model: \$model isVehicleModelOp: true requiresWakeup: true " +
            "}) { success sequenceNumber } }"

    /**
     * Legacy Gen 1 signed vehicle command mutation.
     */
    const val SEND_VEHICLE_COMMAND_MUTATION = """
        mutation sendVehicleCommand(${'$'}attrs: VehicleCommandAttributes!) {
          sendVehicleCommand(attrs: ${'$'}attrs) {
            __typename
            id
            command
            state
          }
        }
    """

    /**
     * Parallax command progress & completion WebSocket subscription.
     */
    const val VEHICLE_COMMAND_STATE_PX_SUBSCRIPTION =
        "subscription vehicleCommandStatePx(\$vehicleId: String!, \$commandId: String!) { " +
            "vehicleCommandStatePx(vehicleId: \$vehicleId, commandId: \$commandId) { payload } }"

    const val ENROLL_PHONE_MUTATION =
        "mutation EnrollPhone(\$attrs: EnrollPhoneAttributes!) { enrollPhone(attrs: \$attrs) { __typename success } }"

    const val DISENROLL_PHONE_MUTATION =
        "mutation DisenrollPhone(\$attrs: DisenrollPhoneAttributes!) { disenrollPhone(attrs: \$attrs) { __typename success } }"

    const val DRIVERS_AND_KEYS_QUERY =
        "query DriversAndKeys(\$vehicleId: String) { getVehicle(id: \$vehicleId) { __typename id vin invitedUsers { " +
            "__typename ... on ProvisionedUser { firstName lastName email roles userId devices { " +
            "type mappedIdentityId id hrid deviceName isPaired isEnabled } } " +
            "... on UnprovisionedUser { email inviteId status } } } }"
}
