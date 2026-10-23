"""Stream original SQL rows into bounded counts/digests, retaining exact float bits."""
import hashlib
import json


def capture(connection,guard,limits):
    results={};total_bytes=0;total_rows=0
    for table,prefix in [('landcover_polygon',''),('landcover_label','osm_id, name, ')]:
        digest=hashlib.sha256();count=0;points=0;invalid=0;empty=0;by_zoom={}
        with connection.cursor(name='rbt_summary_'+table) as cursor:
            cursor.itersize=16
            order=('osm_id,name,' if prefix else '')+'leaf_type,leaf_cycle,intermittent,area'
            cursor.execute(f"SELECT {prefix}subclass,leaf_type,leaf_cycle,intermittent,z_level,area,encode(float4send(area),'hex'),"
                           "ST_SRID(geometry),ST_IsValid(geometry),ST_IsEmpty(geometry),ST_GeometryType(geometry),"
                           "ST_NPoints(geometry),encode(ST_AsEWKB(geometry),'hex') "
                           f"FROM export.{table} ORDER BY z_level,subclass,{order},encode(ST_AsEWKB(geometry),'hex')")
            columns=(['osmId','name'] if prefix else [])+['subclass','leafType','leafCycle','intermittent','zoom','area','areaFloat32Hex','srid','valid','empty','geometryType','points','ewkbHex']
            for row in cursor:
                guard();value=dict(zip(columns,row))
                raw=json.dumps(value,sort_keys=True,separators=(',',':'),ensure_ascii=False).encode('utf-8')+b'\n'
                total_rows+=1;total_bytes+=len(raw)
                if len(raw)>limits['rowBytes'] or total_rows>limits['captureRows'] or total_bytes>limits['captureBytes']:raise ValueError('Regional SQL summary exceeds its bounded row/count/byte budget')
                digest.update(raw);count+=1;points+=value['points'] or 0;invalid+=value['valid'] is False;empty+=value['empty'] is True
                zoom=str(value['zoom']);by_zoom[zoom]=by_zoom.get(zoom,0)+1
        results[table]={'rows':count,'points':points,'invalidRows':invalid,'emptyRows':empty,'byZoom':by_zoom,'orderedRowsSha256':digest.hexdigest()}
    return {'scope':'bounded-server-cursor-original-export-rows','allRowsCapturedInReceipt':False,
            'encoding':'sorted-field compact UTF-8 JSON row plus LF; exact areaFloat32Hex retained',
            'serverCursorBatchRows':16,'rows':total_rows,'streamedBytes':total_bytes,'layers':results}
