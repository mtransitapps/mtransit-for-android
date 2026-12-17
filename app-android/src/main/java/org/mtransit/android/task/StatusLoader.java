package org.mtransit.android.task;

import androidx.annotation.Discouraged;
import androidx.annotation.MainThread;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.mtransit.android.commons.MTLog;
import org.mtransit.android.commons.RuntimeUtils;
import org.mtransit.android.commons.data.POIStatus;
import org.mtransit.android.commons.provider.status.StatusProviderContract;
import org.mtransit.android.data.POIManager;
import org.mtransit.android.data.StatusProviderProperties;
import org.mtransit.android.datasource.DataSourceRequestManager;
import org.mtransit.android.datasource.DataSourcesRepository;
import org.mtransit.android.ui.MTApplication;

import java.util.Collection;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import javax.inject.Inject;
import javax.inject.Singleton;

import kotlinx.coroutines.Dispatchers;
import kotlinx.coroutines.ExecutorsKt;

@Singleton
public class StatusLoader implements MTLog.Loggable {

	private static final String LOG_TAG = StatusLoader.class.getSimpleName();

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
	public StatusLoader(
			@NonNull DataSourcesRepository dataSourcesRepository,
			@NonNull DataSourceRequestManager dataSourceRequestManager
	) {
		this.dataSourcesRepository = dataSourcesRepository;
		this.dataSourceRequestManager = dataSourceRequestManager;
	}

	@NonNull
	private final HashMap<String, ThreadPoolExecutor> fetchStatusExecutors = new HashMap<>();

	private static final int MAX_CORE = 2;
	private static final int CORE_POOL_SIZE = Math.min(RuntimeUtils.NUMBER_OF_CORES, MAX_CORE) + 1;
	private static final int MAX_POOL_SIZE = Math.min(RuntimeUtils.NUMBER_OF_CORES, MAX_CORE) * 2 + 1;

	@NonNull
	private ThreadPoolExecutor getFetchStatusExecutor(@NonNull String statusProviderAuthority) {
		ThreadPoolExecutor threadPoolExecutor = this.fetchStatusExecutors.get(statusProviderAuthority);
		if (threadPoolExecutor == null) {
			threadPoolExecutor = new ThreadPoolExecutor(
					CORE_POOL_SIZE,
					MAX_POOL_SIZE,
					0L,
					TimeUnit.MILLISECONDS,
					new LIFOBlockingDeque<>()
			);
			this.fetchStatusExecutors.put(statusProviderAuthority, threadPoolExecutor);
		}
		return threadPoolExecutor;
	}

	private boolean isBusy() {
		for (Map.Entry<String, ThreadPoolExecutor> fetchStatusExecutor : this.fetchStatusExecutors.entrySet()) {
			if (fetchStatusExecutor.getValue() != null && fetchStatusExecutor.getValue().getActiveCount() > 0) {
				return true;
			}
		}
		return false;
	}

	@Discouraged(message = "No guarantee we are only cancelling the right status fetches")
	public void clearAllTasks() {
		final Iterator<Map.Entry<String, ThreadPoolExecutor>> it = this.fetchStatusExecutors.entrySet().iterator();
		while (it.hasNext()) {
			final Map.Entry<String, ThreadPoolExecutor> fetchStatusExecutor = it.next();
			if (fetchStatusExecutor.getValue() != null) {
				fetchStatusExecutor.getValue().shutdown();
			}
			it.remove();
		}
	}

	@MainThread
	public boolean triggerRefresh(
			@NonNull POIManager poim,
			@NonNull StatusProviderContract.Filter statusFilter,
			@Nullable StatusLoader.StatusLoaderListener listener,
			boolean skipIfBusy
	) {
		if (skipIfBusy && isBusy()) return false;
		final Collection<StatusProviderProperties> providers = this.dataSourcesRepository.getStatusProviders(poim.poi.getAuthority());
		if (!providers.isEmpty()) {
			for (StatusProviderProperties provider : providers) {
				if (provider == null) continue;
				this.dataSourceRequestManager.findStatusFuture(provider, statusFilter, MTApplication.getAppScope(), getFetchStatusExecutor(provider.getAuthority()))
						.whenCompleteAsync((status, throwable) -> {
							if (throwable != null) {
								MTLog.w(this, throwable, "Error while fetching status for %s!", provider);
								return;
							}
							if (status == null) {
								MTLog.d(this, "No status for %s!", provider);
								return;
							}
							boolean statusChanged = poim.setStatus(status); // filter no data or not useful or older than current status
							if (statusChanged && listener != null) {
								listener.onStatusLoaded(status);
							}
						}, ExecutorsKt.asExecutor(Dispatchers.getMain()));
			}
		}
		return true;
	}

	public static class LIFOBlockingDeque<E> extends LinkedBlockingDeque<E> implements MTLog.Loggable {

		private static final String LOG_TAG = LIFOBlockingDeque.class.getSimpleName();

		@NonNull
		@Override
		public String getLogTag() {
			return LOG_TAG;
		}

		private static final long serialVersionUID = -2614488162524238781L;

		@Override
		public boolean offer(@NonNull E e) {
			return super.offerFirst(e);
		}

		@Override
		public boolean offer(@NonNull E e, long timeout, @NonNull TimeUnit unit) throws InterruptedException {
			return super.offerFirst(e, timeout, unit);
		}

		@Override
		public boolean add(@NonNull E e) {
			return super.offerFirst(e);
		}

		@Override
		public void put(@NonNull E e) throws InterruptedException {
			super.putFirst(e);
		}
	}

	public interface StatusLoaderListener {
		@MainThread
		void onStatusLoaded(@NonNull POIStatus status);
	}
}
