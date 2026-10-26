"""Bounded selected-view validation and unique readonly residency observation.

Observations are not policy attestations. Original timestamps, selected alias
undercounting, public page eligibility and V1 view validation are retained.
Native queries can outlast the sampling budget: callers must supervise this
operation off their guard loop and stop their owned producer on timeout.
"""
import ctypes
import threading
import time

import numpy as np

from lib import windows_mapped_residency_v1 as base
from lib import windows_mapped_residency_v2 as geometry

SOURCE = 'owned-readonly-residency-observation-v6'
PAGE = 4096


def validate_views(process, leases, views, *, workers, cancelled=None):
    """Run every original V1 view check before returning; bound all workers.

    Claims and file leases must stay held until all native API calls return.
    A supervisor must handle a native call that fails to return promptly.
    """
    pending = iter(views)
    lock = threading.Lock()
    stop = threading.Event()
    errors = []
    def work():
        try:
            while not stop.is_set():
                if cancelled is not None:cancelled()
                with lock:
                    if stop.is_set():return
                    view = next(pending,None)
                if view is None:return
                base._validate_view(process,leases[view.file_key],view)
        except BaseException as error:
            with lock:errors.append(error)
            stop.set()
    launched = []
    try:
        for _ in range(min(workers,len(views))):
            thread = threading.Thread(target=work,daemon=True,name='rbt-view-check-v5')
            thread.start();launched.append(thread)
    except BaseException:
        stop.set();raise
    finally:
        for thread in launched:thread.join()
    if errors:raise errors[0]


def sample_registered_views(process, leases, views, *, page_size=PAGE,
        batch_pages=8192, maximum_query_pages=3145728, chunk_pages=16384,
        pilot_pages_per_chunk=16, target_bytes=8*1024**3,
        maximum_seconds=1.5, workers=8, validation_workers=32, cancelled=None, clock=time.monotonic_ns):
    if type(validation_workers) is not int or not 1 <= validation_workers <= 32:
        raise ValueError('Use one through 32 bounded mapping-validation workers')
    if page_size != PAGE or type(workers) is not int or not 1 <= workers <= 8:
        raise ValueError('Use 4-KiB pages and one through eight query workers')
    geometry.validate_options(batch_pages=batch_pages, maximum_query_pages=maximum_query_pages,
        chunk_pages=chunk_pages, pilot_pages_per_chunk=pilot_pages_per_chunk,
        target_bytes=target_bytes, maximum_seconds=maximum_seconds)
    started = clock()
    if type(started) is not int or started < 0:
        raise RuntimeError('Invalid sampler clock')
    deadline = started+int(maximum_seconds*1e9)

    def now():
        value = clock()
        if type(value) is not int or value < started:
            raise RuntimeError('Invalid sampler clock')
        return value

    def running():
        if cancelled is not None:cancelled()
        return now() < deadline

    process.validate()
    for lease in leases.values():lease.validate()
    plan = base.plan_unique_ranges(views, {k:v.metadata for k,v in leases.items()})
    # Pilots are metadata-only hints from the trusted registry. They never
    # count as evidence. Validate the OS mapping/offset of every view selected
    # for a full query before any of its pages can contribute residency.
    chunks = geometry.chunks_for_plan(plan, chunk_pages)
    at = 0
    for span in plan:
        amount = (span['bytes']//PAGE + chunk_pages - 1)//chunk_pages
        for chunk in chunks[at:at+amount]:
            chunk['registeredView'] = span['view']
        at += amount
    if at != len(chunks):raise RuntimeError('Chunk/view inventory differs')
    lock = threading.Lock()
    stop = threading.Event()
    errors = []
    metrics = {'queryApiNanoseconds':0, 'maximumQueryApiNanoseconds':0,
               'vectorNanoseconds':0, 'batchCount':0}

    def query(values):
        process.validate()
        tick = time.monotonic_ns()
        if not process.p.QueryWorkingSetEx(process.handle, values.ctypes.data, values.nbytes):
            raise ctypes.WinError(ctypes.get_last_error())
        queried_at = time.monotonic_ns()
        good = (values[:,1] & base.PUBLIC_ELIGIBILITY_MASK) == base.PUBLIC_ELIGIBILITY_VALUE
        eligible = int(np.count_nonzero(good))
        end = time.monotonic_ns()
        with lock:
            metrics['queryApiNanoseconds'] += queried_at-tick
            metrics['maximumQueryApiNanoseconds'] = max(metrics['maximumQueryApiNanoseconds'],queried_at-tick)
            metrics['vectorNanoseconds'] += end-queried_at
            metrics['batchCount'] += 1
        return good, eligible

    # Sparse probes rank chunks only, with the same global budget as V2.
    ranked = []
    pending = [];pending_chunks = []
    pilot_queried = 0
    pilot_limit = min(maximum_query_pages//2, 131072)

    def flush_pilots():
        nonlocal pilot_queried
        if not pending:return
        values = np.zeros((len(pending),2), dtype=np.uint64)
        values[:,0] = pending
        good, _ = query(values)
        for index, lo, amount in pending_chunks:
            ranked.append((int(np.count_nonzero(good[lo:lo+amount]))/amount,index))
        pilot_queried += len(pending)
        pending.clear();pending_chunks.clear()

    for index, chunk in enumerate(chunks):
        if not running():break
        offsets = geometry.pilot_offsets(chunk['pages'],pilot_pages_per_chunk)
        if pilot_queried+len(pending)+len(offsets)>pilot_limit or len(offsets)>batch_pages:break
        if len(pending)+len(offsets)>batch_pages:flush_pilots()
        # A completed flush can itself exhaust the time budget.
        if not running():break
        pending_chunks.append((index,len(pending),len(offsets)))
        pending.extend(chunk['address']+pos*PAGE for pos in offsets)
    if pending and running():flush_pilots()
    piloted = now()
    scores = {index:score for score,index in ranked}
    order = sorted(range(len(chunks)),key=lambda i:(-scores.get(i,0),i))
    # Bound selected validation by the same global page budget as the full
    # scan. Query workers can stop early, but cannot escape this inventory.
    budget = maximum_query_pages-pilot_queried
    selected_order = []
    for index in order:
        if budget <= 0:break
        selected_order.append(index)
        budget -= min(budget,chunks[index]['pages'])
    order = selected_order
    unique_views = {chunks[index]['registeredView'] for index in order}
    validate_views(process, leases, unique_views, workers=validation_workers, cancelled=cancelled)
    before = process.memory()
    validated = now()
    positions = [0]*len(chunks)
    cursor = reserved = eligible = counted = 0
    stop_reason = 'all-selected-pages'

    def work():
        nonlocal cursor, reserved, eligible, counted, stop_reason
        try:
            values = np.empty((batch_pages,2),dtype=np.uint64)
            offsets = np.arange(batch_pages,dtype=np.uint64)*PAGE
            while not stop.is_set():
                with lock:
                    if stop.is_set():return
                    if not running():stop_reason='time-budget';return
                    if eligible*PAGE>=target_bytes:stop_reason='target-reached';return
                    if pilot_queried+reserved>=maximum_query_pages:stop_reason='query-budget';return
                    while cursor<len(order) and positions[order[cursor]]==chunks[order[cursor]]['pages']:
                        cursor += 1
                    if cursor==len(order):return
                    index = order[cursor];chunk = chunks[index];pos = positions[index]
                    amount = min(batch_pages,chunk['pages']-pos,maximum_query_pages-pilot_queried-reserved)
                    positions[index] += amount;reserved += amount
                batch = values[:amount]
                batch[:,0] = offsets[:amount]+chunk['address']+pos*PAGE
                batch[:,1] = 0
                _, found = query(batch)
                with lock:eligible += found;counted += amount
        except BaseException as error:
            with lock:errors.append(error)
            stop.set()

    threads = [threading.Thread(target=work,daemon=True,name='rbt-residency-v6') for _ in range(workers)]
    launched = []
    try:
        for thread in threads:thread.start();launched.append(thread)
    except BaseException:
        stop.set()
        raise
    finally:
        # No observation or resource release until every native call returns,
        # including a partially failed worker launch. External supervision is
        # mandatory; the enclosing manager keeps its guard loop nonblocking.
        for thread in launched:thread.join()
    if errors:raise errors[0]
    if counted != reserved:raise RuntimeError('Incomplete residency query reservation')
    scanned = now()
    queried = pilot_queried+counted
    if eligible*PAGE>=target_bytes:stop_reason='target-reached'
    elif queried>=maximum_query_pages:stop_reason='query-budget'
    elif any(positions[i]<chunks[i]['pages'] for i in range(len(chunks))):stop_reason='time-budget'
    validate_views(process, leases, unique_views, workers=validation_workers, cancelled=cancelled)
    after = process.memory()
    for lease in leases.values():lease.validate()
    process.validate();completed = now()
    return {'source':SOURCE,'status':'observation-only','policyEligible':False,
        'sampleStartedMonotonicNs':started,'sampleCompletedMonotonicNs':completed,
        'pid':process.pid,'creationFileTime':process.birth,'registeredViews':len(views),'validatedViews':len(unique_views),
        'selectedUniqueFileBytes':sum(s['bytes'] for s in plan),
        'queriedPages':queried,'pilotQueriedPages':pilot_queried,'countedQueriedPages':counted,
        'eligibleReadonlySharedResidentPages':eligible,
        'observedReadonlySharedResidentBytesLowerBound':eligible*PAGE,
        **metrics,'batchPages':batch_pages,'pageSizeBytes':PAGE,'workers':workers,'validationWorkers':validation_workers,
        'chunkPages':chunk_pages,'chunkCount':len(chunks),'pilotedChunks':len(ranked),
        'fullChunks':sum(positions[i]==c['pages'] for i,c in enumerate(chunks)),
        'partialChunks':sum(0<positions[i]<c['pages'] for i,c in enumerate(chunks)),
        'stopReason':stop_reason,'targetBytes':target_bytes,'maximumQueryPages':maximum_query_pages,
        'maximumSeconds':maximum_seconds,'coverageBudgetReached':stop_reason=='query-budget',
        'validationBeforeNanoseconds':validated-piloted,'pilotPhaseNanoseconds':piloted-started,
        'scanPhaseNanoseconds':scanned-piloted,'validationAfterNanoseconds':completed-scanned,
        'processBefore':before,'processAfter':after,
        'limitations':['Pilots contribute zero resident evidence; all counted full-scan pages are unique.',
            'Concurrent in-flight queries can exceed the target, never the global page budget.',
            'Only public eligible flags count; original time includes every query and validation.',
            'All budget-selected full-query views are validated before and after queries.',
            'Uncounted sparse pilots rank trusted registered addresses without contributing evidence.',
            'A native call may exceed the deadline; external supervision is mandatory.',
            'File cleanliness and trusted offset provenance remain separate obligations.',
            'Sampler never reads, faults, prefetches or locks target mapped data.']}
