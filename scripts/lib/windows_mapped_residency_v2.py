"""Bounded hot-region search; count fully queried unique pages, never pilots.

Reuse V1's qualified ownership, view validation and alias exclusion. Sparse
pilot queries only order disjoint chunks. They never add residency evidence.
This observation remains ineligible for policy until a trusted launcher binds
the actual producer, clean leases, claims, identity and original timestamp.
"""
from array import array
import ctypes
import math
import time

from lib import windows_mapped_residency_v1 as base


SOURCE = 'owned-readonly-residency-observation-v2'
PAGE = 4096


def validate_options(*, batch_pages, maximum_query_pages, chunk_pages,
                     pilot_pages_per_chunk, target_bytes, maximum_seconds):
    for name, value, lo, hi in (
        ('batch pages', batch_pages, 1, 65536),
        ('query pages', maximum_query_pages, 1, 16777216),
        ('chunk pages', chunk_pages, 16, 262144),
        ('pilot pages', pilot_pages_per_chunk, 1, 64),
        ('target bytes', target_bytes, PAGE, 64*1024**3)):
        if type(value) is not int or not lo <= value <= hi:
            raise ValueError('Invalid bounded '+name)
    if pilot_pages_per_chunk > chunk_pages or target_bytes % PAGE:
        raise ValueError('Pilot/chunk geometry or target alignment differs')
    if (type(maximum_seconds) not in (int, float) or not math.isfinite(maximum_seconds)
            or not 0 < maximum_seconds <= 1.5):
        raise ValueError('Sampler time budget must be finite and in (0, 1.5] seconds')


def chunks_for_plan(plan, chunk_pages):
    """Keep each unique assigned file page in exactly one full-scan chunk."""
    if sum((span['bytes']//PAGE+chunk_pages-1)//chunk_pages for span in plan)>65536:
        raise ValueError('Selected map exceeds bounded chunk inventory')
    chunks = []
    for span in plan:
        pages = span['bytes']//PAGE
        for pos in range(0, pages, chunk_pages):
            count = min(chunk_pages, pages-pos)
            chunks.append({'address':span['address']+pos*PAGE, 'pages':count,
                           'fileOffset':span['fileOffset']+pos*PAGE,
                           'fileKey':span['view'].file_key})
    return chunks


def pilot_offsets(pages, count):
    count = min(pages, count)
    # Midpoints cover the chunk without integer-rounding duplicates.
    return [(2*i+1)*pages//(2*count) for i in range(count)]


def sample_registered_views(process, leases, views, *, page_size=PAGE,
        batch_pages=8192, maximum_query_pages=3145728, chunk_pages=16384,
        pilot_pages_per_chunk=16, target_bytes=8*1024**3,
        maximum_seconds=1.5, cancelled=None, clock=time.monotonic_ns):
    if page_size != PAGE:
        raise ValueError('This observer requires 4-KiB pages')
    validate_options(batch_pages=batch_pages, maximum_query_pages=maximum_query_pages,
        chunk_pages=chunk_pages, pilot_pages_per_chunk=pilot_pages_per_chunk,
        target_bytes=target_bytes, maximum_seconds=maximum_seconds)
    started = clock()
    if type(started) is not int or started < 0:
        raise RuntimeError('Invalid sampler clock')
    deadline = started+int(maximum_seconds*1e9)
    process.validate()
    for lease in leases.values():lease.validate()
    plan = base.plan_unique_ranges(views, {k:v.metadata for k,v in leases.items()})
    unique_views = set(views)
    for view in unique_views:base._validate_view(process, leases[view.file_key], view)
    before = process.memory()
    chunks = chunks_for_plan(plan, chunk_pages)
    queried = pilot_queried = counted_queried = eligible = batches = 0
    pilot_batch_count = full_chunks = partial_chunks = 0
    stop_reason = 'all-selected-pages'
    ranked = []

    def running():
        if cancelled is not None:cancelled()  # raises; never release live resources here
        current = clock()
        if type(current) is not int or current < started:
            raise RuntimeError('Invalid sampler clock')
        return current < deadline

    def query(addresses):
        nonlocal queried, batches
        process.validate()
        values = array('Q', [0])*(len(addresses)*2)
        values[0::2] = array('Q', addresses)
        storage = (ctypes.c_uint64*len(values)).from_buffer(values)
        if not process.p.QueryWorkingSetEx(process.handle, ctypes.addressof(storage), len(values)*8):
            raise ctypes.WinError(ctypes.get_last_error())
        queried += len(addresses);batches += 1
        return sum((v & base.PUBLIC_ELIGIBILITY_MASK)==base.PUBLIC_ELIGIBILITY_VALUE for v in values[1::2])

    # Batch pilots across chunks to keep API calls bounded on a large planet
    # map. Leave at least half the query budget for actual counted pages.
    pending = [];pending_chunks = []
    pilot_limit = min(maximum_query_pages//2, 131072)
    def flush_pilots():
        nonlocal pilot_queried, pilot_batch_count
        if not pending:return
        # Return individual flags, retaining exact per-chunk scores. Pilots
        # deliberately contribute zero to the reported resident lower bound.
        process.validate()
        values = array('Q', [0])*(len(pending)*2);values[0::2] = array('Q', pending)
        storage = (ctypes.c_uint64*len(values)).from_buffer(values)
        if not process.p.QueryWorkingSetEx(process.handle, ctypes.addressof(storage), len(values)*8):
            raise ctypes.WinError(ctypes.get_last_error())
        flags = values[1::2]
        for index, lo, amount in pending_chunks:
            score = sum((v & base.PUBLIC_ELIGIBILITY_MASK)==base.PUBLIC_ELIGIBILITY_VALUE for v in flags[lo:lo+amount])
            ranked.append((score/amount, index))
        pilot_queried += len(pending);pilot_batch_count += 1
        pending.clear();pending_chunks.clear()

    for index, chunk in enumerate(chunks):
        if not running():stop_reason='time-budget';break
        offsets = pilot_offsets(chunk['pages'], pilot_pages_per_chunk)
        if pilot_queried+len(pending)+len(offsets)>pilot_limit:
            # Unpiloted chunks remain eligible for the fallback full scan.
            break
        if len(pending)+len(offsets)>batch_pages:
            flush_pilots()
        # A pilot group may exceed a deliberately tiny batch budget. Split
        # by treating that chunk as unpiloted; full queries still obey it.
        if len(offsets)>batch_pages:break
        pending_chunks.append((index,len(pending),len(offsets)))
        pending.extend(chunk['address']+p*PAGE for p in offsets)
    if pending and running():flush_pilots()
    queried += pilot_queried;batches += pilot_batch_count
    scores = dict((index,score) for score,index in ranked)
    order = sorted(range(len(chunks)), key=lambda i:(-scores.get(i,0),i))
    for index in order:
        chunk=chunks[index];position=0
        while position<chunk['pages']:
            if not running():stop_reason='time-budget';break
            if queried>=maximum_query_pages:stop_reason='query-budget';break
            if eligible*PAGE>=target_bytes:stop_reason='target-reached';break
            amount=min(batch_pages,chunk['pages']-position,maximum_query_pages-queried)
            start=chunk['address']+position*PAGE
            eligible += query(range(start,start+amount*PAGE,PAGE))
            counted_queried += amount;position += amount
        if position==chunk['pages']:full_chunks += 1
        elif position:partial_chunks += 1
        if stop_reason!='all-selected-pages':break
    # A target/budget reached on the last complete chunk still gets its
    # accurate reason, without inventing unqueried page coverage.
    if eligible*PAGE>=target_bytes:stop_reason='target-reached'
    elif queried>=maximum_query_pages:stop_reason='query-budget'
    for view in unique_views:base._validate_view(process, leases[view.file_key], view)
    after=process.memory()
    for lease in leases.values():lease.validate()
    process.validate();completed=clock()
    if type(completed) is not int or completed<started:
        raise RuntimeError('Invalid sampler clock')
    return {'source':SOURCE,'status':'observation-only','policyEligible':False,
        'sampleStartedMonotonicNs':started,'sampleCompletedMonotonicNs':completed,
        'pid':process.pid,'creationFileTime':process.birth,'registeredViews':len(views),
        'selectedUniqueFileBytes':sum(s['bytes'] for s in plan),
        'queriedPages':queried,'pilotQueriedPages':pilot_queried,
        'countedQueriedPages':counted_queried,'eligibleReadonlySharedResidentPages':eligible,
        'observedReadonlySharedResidentBytesLowerBound':eligible*PAGE,
        'batchCount':batches,'batchPages':batch_pages,'pageSizeBytes':PAGE,
        'chunkPages':chunk_pages,'chunkCount':len(chunks),'pilotedChunks':len(ranked),
        'fullChunks':full_chunks,'partialChunks':partial_chunks,'stopReason':stop_reason,
        'targetBytes':target_bytes,'maximumQueryPages':maximum_query_pages,
        'maximumSeconds':maximum_seconds,'coverageBudgetReached':stop_reason=='query-budget',
        'processBefore':before,'processAfter':after,
        'limitations':['Pilot pages order full scans and contribute zero resident evidence.',
            'Unqueried pages and other aliases contribute zero resident evidence.',
            'Only actual eligible flags on unique full-scan file pages are counted.',
            'Sampling and validation span time; no atomic memory reservation.',
            'File cleanliness and trusted offset provenance remain separate obligations.',
            'Sampler never reads, faults, prefetches or locks target mapped data.']}
