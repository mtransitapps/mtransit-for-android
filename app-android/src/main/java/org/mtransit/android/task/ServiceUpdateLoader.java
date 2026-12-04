package org.mtransit.android.task;

import android.annotation.SuppressLint;

import androidx.annotation.Discouraged;
import androidx.annotation.MainThread;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.mtransit.android.commons.Constants;
import org.mtransit.android.commons.MTLog;
import org.mtransit.android.commons.RuntimeUtils;
import org.mtransit.android.commons.data.ServiceUpdates;
import org.mtransit.android.commons.provider.serviceupdate.ServiceUpdateProviderContract;
import org.mtransit.android.data.POIManager;
import org.mtransit.android.data.RouteDirectionManager;
import org.mtransit.android.data.RouteManager;
import org.mtransit.android.data.ServiceUpdateProviderProperties;
import org.mtransit.android.datasource.DataSourceRequestManager;
import org.mtransit.android.datasource.DataSourcesRepository;
import org.mtransit.android.ui.MTApplication;

import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import javax.inject.Inject;
import javax.inject.Singleton;

import kotlinx.coroutines.Dispatchers;
import kotlinx.coroutines.ExecutorsKt;

@Singleton
public class ServiceUpdateLoader implements MTLog.Loggable {

	private static final String LOG_TAG = ServiceUpdateLoader.class.getSimpleName();

	@NonNull
	@Override
	public String getLogTag() {
		return LOG_TAG;
	}

	@NonNull
	private final DataSourcesRepository dataSourcesRepository;

	@NonNull
	private final DataSourceRequestManager dataSourceRequestManager;

	@Inject
	public ServiceUpdateLoader(
			@NonNull DataSourcesRepository dataSourcesRepository,
			@NonNull DataSourceRequestManager dataSourceRequestManager
	) {
		this.dataSourcesRepository = dataSourcesRepository;
		this.dataSourceRequestManager = dataSourceRequestManager;
	}

	@Nullable
	private ThreadPoolExecutor fetchServiceUpdateExecutor;

	private static final int CORE_POOL_SIZE = RuntimeUtils.NUMBER_OF_CORES > 1 ? RuntimeUtils.NUMBER_OF_CORES / 2 : 1;
	private static final int MAX_POOL_SIZE = RuntimeUtils.NUMBER_OF_CORES > 1 ? RuntimeUtils.NUMBER_OF_CORES / 2 : 1;

	@NonNull
	private ThreadPoolExecutor getFetchServiceUpdateExecutor() {
		if (this.fetchServiceUpdateExecutor == null) {
			this.fetchServiceUpdateExecutor = new ThreadPoolExecutor(CORE_POOL_SIZE, MAX_POOL_SIZE, 0L, TimeUnit.MILLISECONDS,
					new LIFOBlockingDeque<>());
		}
		return fetchServiceUpdateExecutor;
	}

	private boolean isBusy() {
		return getActiveCount() > 0;
	}

	private int getActiveCount() {
		return this.fetchServiceUpdateExecutor == null ? 0 : this.fetchServiceUpdateExecutor.getActiveCount();
	}

	@SuppressWarnings("unused")
	private long getTaskCount() {
		return this.fetchServiceUpdateExecutor == null ? 0 : this.fetchServiceUpdateExecutor.getTaskCount();
	}

	@Discouraged(message = "No guarantee we are only cancelling the right service updates fetches")
	public void clearAllTasks() {
		if (this.fetchServiceUpdateExecutor != null) {
			this.fetchServiceUpdateExecutor.shutdown();
			this.fetchServiceUpdateExecutor = null;
		}
	}

	public boolean triggerRefresh(
			@NonNull POIManager poim,
			@NonNull ServiceUpdateProviderContract.Filter serviceUpdateFilter,
			@Nullable Collection<ServiceUpdateLoaderListener> listeners,
			boolean skipIfBusy
	) {
		// SUPPORTED BY ALL SERVICE UPDATE PROVIDERS
		return triggerRefresh(
				poim.poi.getAuthority(),
				poim.poi.getUUID(),
				poim,
				serviceUpdateFilter,
				listeners,
				skipIfBusy
		);
	}

	private static final Collection<String> ROUTE_DIRECTION_NOT_SUPPORTED;

	static {
		Set<String> collection = new HashSet<>();
		collection.add("org.mtransit.android.ca_montreal_stm_subway" + (Constants.IS_DEBUG_BUILD ? ".debug" : "") + ".gtfs"); // + ".stminfo"
		ROUTE_DIRECTION_NOT_SUPPORTED = collection;
	}

	public boolean triggerRefresh(
			@NonNull RouteDirectionManager routeDirectionM,
			@NonNull ServiceUpdateProviderContract.Filter serviceUpdateFilter,
			@Nullable Collection<ServiceUpdateLoaderListener> listeners,
			boolean skipIfBusy
	) {
		if (ROUTE_DIRECTION_NOT_SUPPORTED.contains(routeDirectionM.getAuthority())) return true; // not skipped // not supported
		return triggerRefresh(
				routeDirectionM.getAuthority(),
				routeDirectionM.getRouteDirection().getUUID(),
				routeDirectionM,
				serviceUpdateFilter,
				listeners,
				skipIfBusy
		);
	}

	private static final Collection<String> ROUTE_NOT_SUPPORTED;

	static {
		Set<String> collection = new HashSet<>();
		collection.add("org.mtransit.android.ca_laval_stl_bus" + (Constants.IS_DEBUG_BUILD ? ".debug" : "") + ".gtfs"); // + ".nextbus"
		// STM buses now uses new GTFS-like API
		// collection.add("org.mtransit.android.ca_montreal_stm_bus" + (Constants.IS_DEBUG_BUILD ? ".debug" : "") + ".gtfs"); // + ".stminfoapi"
		ROUTE_NOT_SUPPORTED = collection;
	}

	public boolean triggerRefresh(
			@NonNull RouteManager routeM,
			@NonNull ServiceUpdateProviderContract.Filter serviceUpdateFilter,
			@Nullable Collection<ServiceUpdateLoaderListener> listeners,
			boolean skipIfBusy
	) {
		if (ROUTE_NOT_SUPPORTED.contains(routeM.getAuthority())) return true; // not skipped // not supported
		return triggerRefresh(
				routeM.getAuthority(),
				routeM.getRoute().getUUID(),
				routeM,
				serviceUpdateFilter,
				listeners,
				skipIfBusy
		);
	}

	@MainThread
	private boolean triggerRefresh(
			@NonNull String targetAuthority,
			@NonNull String targetUUID,
			@NonNull ServiceUpdateLoaderListener mainListener,
			@NonNull ServiceUpdateProviderContract.Filter serviceUpdateFilter,
			@Nullable Collection<ServiceUpdateLoaderListener> listeners,
			boolean skipIfBusy
	) {
		if (skipIfBusy && isBusy()) return false;
		final Collection<ServiceUpdateProviderProperties> providers = this.dataSourcesRepository.getServiceUpdateProviders(targetAuthority);
		if (providers.isEmpty()) return true;
		for (ServiceUpdateProviderProperties provider : providers) {
			if (provider == null) continue;
			this.dataSourceRequestManager.findServiceUpdatesFuture(provider, serviceUpdateFilter, MTApplication.getAppScope(), getFetchServiceUpdateExecutor())
					.whenCompleteAsync((serviceUpdates, throwable) -> {
						if (throwable != null) {
							MTLog.w(this, throwable, "Error while fetching service updates for %s!", provider);
							return;
						}
						if (serviceUpdates == null) {
							MTLog.d(this, "No service updates for %s!", provider);
							return;
						}
						mainListener.onServiceUpdatesLoaded(targetUUID, serviceUpdates);
						if (listeners != null) {
							for (ServiceUpdateLoaderListener listener : listeners) {
								listener.onServiceUpdatesLoaded(targetUUID, serviceUpdates);
							}
						}
					}, ExecutorsKt.asExecutor(Dispatchers.getMain()));
		}
		return true;
	}

	@SuppressLint("UnknownNullness") // FIXME
	public static class LIFOBlockingDeque<E> extends LinkedBlockingDeque<E> implements MTLog.Loggable {

		private static final String LOG_TAG = LIFOBlockingDeque.class.getSimpleName();

		@NonNull
		@Override
		public String getLogTag() {
			return LOG_TAG;
		}

		private static final long serialVersionUID = -470545646554946137L;

		@Override
		public boolean offer(E e) {
			return super.offerFirst(e);
		}

		@Override
		public boolean offer(E e, long timeout, TimeUnit unit) throws InterruptedException {
			return super.offerFirst(e, timeout, unit);
		}

		@Override
		public boolean add(E e) {
			return super.offerFirst(e);
		}

		@Override
		public void put(E e) throws InterruptedException {
			super.putFirst(e);
		}
	}

	public interface ServiceUpdateLoaderListener {
		@MainThread
		void onServiceUpdatesLoaded(@NonNull String targetUUID, @NonNull ServiceUpdates serviceUpdates);
	}
}
