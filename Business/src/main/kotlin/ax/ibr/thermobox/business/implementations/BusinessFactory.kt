package ax.ibr.thermobox.business.implementations

import ax.ibr.thermobox.business.hierarchy.HierarchyCache
import ax.ibr.thermobox.persistence.dataservices.PersistenceFactory
import ax.ibr.thermobox.business.io.mqtt.MqttDriver
import ax.ibr.thermobox.common.services.RoomService
import ax.ibr.thermobox.common.services.RoomTempAttrService
import ax.ibr.thermobox.common.services.TemperatureService
import ax.ibr.thermobox.common.services.UserService
import ax.ibr.thermobox.business.protocols.ProtocolDriver
import ax.ibr.thermobox.business.io.mqtt.SimulatedProtocolDriver
import ax.ibr.thermobox.common.services.RoomRoomAttrService
import ax.ibr.thermobox.common.services.ClimateService
import ax.ibr.thermobox.common.services.FavoriteService
import ax.ibr.thermobox.common.services.HierarchyService
import ax.ibr.thermobox.common.services.RoomImageService
import ax.ibr.thermobox.common.services.AccessService
import ax.ibr.thermobox.common.services.UserGroupService
import ax.ibr.thermobox.business.update.UpdateServiceImpl
import ax.ibr.thermobox.business.config.ConfigDriver
import ax.ibr.thermobox.business.alerts.AlertConfig
import ax.ibr.thermobox.business.audit.AuditLog
import ax.ibr.thermobox.business.alerts.AlertMonitor
import ax.ibr.thermobox.business.alerts.AlertSecrets
import ax.ibr.thermobox.business.alerts.AlertSender
import ax.ibr.thermobox.business.alerts.AlertService
import ax.ibr.thermobox.business.alerts.AlertView
import ax.ibr.thermobox.business.alerts.ChannelSender
import ax.ibr.thermobox.business.alerts.WebhookSender
import ax.ibr.thermobox.business.climate.ClimateSnapshot
import ax.ibr.thermobox.business.registration.Invitations
import ax.ibr.thermobox.business.registration.RegistrationConfig
import ax.ibr.thermobox.business.registration.RegistrationLimiter
import ax.ibr.thermobox.common.entities.kind

object BusinessFactory {

    private val temperatureServiceInstance: TemperatureService by lazy { TemperatureServiceImpl() }
    private val roomServiceInstance: RoomService by lazy { RoomServiceImpl() }
    private val userServiceInstance: UserService by lazy { UserServiceImpl() }
    private val roomTempAttrServiceInstance: RoomTempAttrService by lazy { RoomTempAttrServiceImpl() }
    private val roomRoomAttrServiceInstance: RoomRoomAttrService by lazy { RoomRoomAttrServiceImpl() }
    private val hierarchyCacheInstance: HierarchyCache by lazy {
        HierarchyCache(PersistenceFactory.getRoomDataService(), PersistenceFactory.getRoomRoomAttrDataService())
    }
    private val hierarchyServiceInstance: HierarchyService by lazy { HierarchyServiceImpl(cache = hierarchyCacheInstance) }
    private val climateServiceInstance: ClimateService by lazy { ClimateServiceImpl() }
    private val favoriteServiceInstance: FavoriteService by lazy { FavoriteServiceImpl() }
    private val roomImageServiceInstance: RoomImageService by lazy { RoomImageServiceImpl() }

    private val accessServiceInstance: AccessService by lazy { AccessServiceImpl() }

    private val updateServiceInstance: UpdateServiceImpl by lazy { UpdateServiceImpl() }

    private val driverInstance: ProtocolDriver by lazy {
        // THERMOBOX_DRIVER / THERMOBOX_MQTT_* (see ConfigDriver)
        val config = ConfigDriver.fromEnvironment()
        when (config.type) {
            ConfigDriver.DriverType.MQTT -> MqttDriver(config.mqttUrl, brokerUser = config.mqttUser, brokerPassword = config.mqttPassword, ca = config.mqttCa)
            ConfigDriver.DriverType.SIMULATED -> SimulatedProtocolDriver()
        }
    }

    fun getTemperatureService(): TemperatureService = temperatureServiceInstance

    fun getRoomService(): RoomService = roomServiceInstance

    fun getUserService(): UserService = userServiceInstance

    fun getRoomTempAttrService(): RoomTempAttrService = roomTempAttrServiceInstance

    fun getRoomRoomAttrService(): RoomRoomAttrService = roomRoomAttrServiceInstance

    fun getHierarchyService(): HierarchyService = hierarchyServiceInstance

    /** The hierarchy in memory, shared by the services (see HierarchyCache). */
    fun getHierarchyCache(): HierarchyCache = hierarchyCacheInstance

    fun getClimateService(): ClimateService = climateServiceInstance

    fun getFavoriteService(): FavoriteService = favoriteServiceInstance

    fun getRoomImageService(): RoomImageService = roomImageServiceInstance

    /** Implementation type: the servers also call start() / stop() on it. */
    fun getUpdateService(): UpdateServiceImpl = updateServiceInstance

    /** Who sees which buildings, floors and rooms. */
    fun getAccessService(): AccessService = accessServiceInstance

    private val userGroupServiceInstance: UserGroupService by lazy { UserGroupServiceImpl() }

    /** Groups of users and the accesses they give. */
    fun getUserGroupService(): UserGroupService = userGroupServiceInstance

    fun getDriver(): ProtocolDriver = driverInstance

    // --- Temperature alerts (THERMOBOX_ALERTS…, see AlertConfig)

    private val alertConfigInstance: AlertConfig by lazy { AlertConfig.fromEnvironment() }

    private val alertSecretsInstance: AlertSecrets by lazy {
        AlertSecrets(alertConfigInstance.dataDirectory.resolve(AlertSecrets.KEY_FILE), alertConfigInstance.secretsKey)
    }

    private val alertSenderInstance: AlertSender by lazy {
        ChannelSender(alertSecretsInstance, webhooks = WebhookSender({ alertConfigInstance.allowPrivateNetworks }))
    }

    private val alertMonitorInstance: AlertMonitor by lazy {
        AlertMonitor(
            store = PersistenceFactory.getAlertDataService(),
            sender = alertSenderInstance,
            config = alertConfigInstance,
            view = { AlertView.of(ClimateSnapshot()) },
            measures = AlertMonitor.measuresOf(roomTempAttrServiceInstance),
        )
    }

    private val alertServiceInstance: AlertService by lazy {
        AlertService(
            store = PersistenceFactory.getAlertDataService(),
            secrets = alertSecretsInstance,
            sender = alertSenderInstance,
            monitor = alertMonitorInstance,
            config = alertConfigInstance,
            kindOf = { id -> hierarchyCacheInstance.tree().elements[id]?.kind },
            view = { AlertView.of(ClimateSnapshot()) },
        )
    }

    /** Watches the rooms and sends the alerts; started by the program (Main). */
    fun getAlertMonitor(): AlertMonitor = alertMonitorInstance

    fun getAlertService(): AlertService = alertServiceInstance

    // --- The log of the changes (Serveur › Journal)

    private val auditLogInstance: AuditLog by lazy {
        AuditLog({ PersistenceFactory.getAuditDataService() }, alertConfigInstance.dataDirectory.resolve("audit.properties"))
    }

    // --- Registrations (THERMOBOX_REGISTRATION_…, see RegistrationConfig)

    private val registrationConfigInstance: RegistrationConfig by lazy { RegistrationConfig.fromEnvironment() }
    private val registrationLimiterInstance: RegistrationLimiter by lazy { RegistrationLimiter(registrationConfigInstance) }
    private val invitationsInstance: Invitations by lazy { Invitations(alertConfigInstance.dataDirectory.resolve("invitations")) }

    /** Who may create an account; read at the start by the program (Main). */
    fun getRegistrationConfig(): RegistrationConfig = registrationConfigInstance

    fun getRegistrationLimiter(): RegistrationLimiter = registrationLimiterInstance

    fun getInvitations(): Invitations = invitationsInstance

    /** Every change made through the API; its daily purge is started by the program (Main). */
    fun getAuditLog(): AuditLog = auditLogInstance

    // --- Server plugins (Serveur › Plugins serveur)

    private val serverPluginsInstance: ax.ibr.thermobox.business.plugins.ServerPlugins by lazy {
        ax.ibr.thermobox.business.plugins.ServerPlugins(
            directory = alertConfigInstance.dataDirectory.resolve("plugins"),
            locks = { PersistenceFactory.getAlertDataService() },
            tablesOf = { id, tables -> PersistenceFactory.getPluginTables(id, tables) },
            data = ax.ibr.thermobox.business.plugins.BusinessPluginData(),
            engine = { pluginEngineInstance.engine },
            engineInfo = { pluginEngineInstance.info },
        )
    }

    // What runs them, a package of its own (PluginEngine.jar), in engine/ of the data folder
    private val pluginEngineInstance: ax.ibr.thermobox.business.plugins.PluginEngineManager by lazy {
        ax.ibr.thermobox.business.plugins.PluginEngineManager(
            directory = alertConfigInstance.dataDirectory.resolve("engine"),
            config = { ax.ibr.thermobox.business.update.UpdateConfig.fromEnvironment() },
            allowed = { serverPluginsInstance.allowed },
            onReady = { serverPluginsInstance.start() },
            onStop = { serverPluginsInstance.haltAll() },
            blockers = { serverPluginsInstance.blockers(it) },
            running = { serverPluginsInstance.runningIds() },
        )
    }

    /** The server plugins; they start with their engine. */
    fun getServerPlugins(): ax.ibr.thermobox.business.plugins.ServerPlugins = serverPluginsInstance

    /** The engine of the server plugins, installed or not; started by the program (Main). */
    fun getPluginEngine(): ax.ibr.thermobox.business.plugins.PluginEngineManager = pluginEngineInstance
}
