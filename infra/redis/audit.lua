-- Local recovery only, while selection for the previous run is blocked.
local events, ids = {}, {}
for _,key in ipairs(redis.call('KEYS','event:{*}:status')) do
    local id = assert(key:match('^event:{(%d+)}:status$'))
    local phase, run = redis.call('GET',key):match('^(%u+):(%w+)$')
    if run == ARGV[1] then
        assert(phase == 'OPEN' or phase == 'SEALED' or phase == 'CLOSED')
        local prefix = 'event:{' .. id .. '}:'
        local config = redis.call('HMGET',prefix..'settings','capacity','startsAt','endsAt','published')
        local n = tonumber(config[4])
        assert(n == redis.call('HLEN',prefix..'winners'))
        assert(n <= tonumber(config[1]) and tonumber(redis.call('GET',prefix..'remaining')) == tonumber(config[1])-n)
        events[id] = {prefix=prefix, phase=phase, n=n, count=0, rows={id,phase,unpack(config)}}
        table.insert(ids,id)
    end
end
local cursor = '-'
repeat
    local batch = redis.call('XRANGE','winner:stream',cursor,'+','COUNT',500)
    for _,entry in ipairs(batch) do
        local fields = entry[2]
        assert(#fields == 6 and fields[1]=='eventId' and fields[3]=='userId' and fields[5]=='rank')
        local e = events[fields[2]]
        if e then
            e.count = e.count+1
            assert(fields[6] == tostring(e.count))
            assert(redis.call('HGET',e.prefix..'winners',fields[4]) == fields[6])
            table.insert(e.rows,entry[1]..':'..fields[4]..':'..fields[6])
        end
        cursor = '('..entry[1]
    end
until #batch < 500
table.sort(ids)
local report = {'verified'}
for _,id in ipairs(ids) do
    local e = events[id]
    assert(e.count == e.n)
    table.insert(report,redis.sha1hex(table.concat(e.rows,'|')))
end
if ARGV[2] then
    assert(redis.call('INFO','server'):match('run_id:(%w+)') == ARGV[2])
    for _,id in ipairs(ids) do
        redis.call('SET',events[id].prefix..'status','RECOVERING:'..ARGV[2])
        redis.call('HSET','winner:recovery',id,events[id].phase..':'..ARGV[2])
    end
end
return report
