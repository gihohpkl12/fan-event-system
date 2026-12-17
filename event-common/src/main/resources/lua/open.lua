local remaining, winners, stream, status, settings = unpack(KEYS)
local capacity, starts, ends = tonumber(ARGV[1]), tonumber(ARGV[2]), tonumber(ARGV[3])
if not capacity or capacity < 1 or capacity > 2147483647 or capacity ~= math.floor(capacity)
        or not starts or not ends or starts < 0 or starts >= ends
        or redis.call('EXISTS', remaining, winners, status, settings) ~= 0
        or redis.call('TYPE', stream).ok ~= 'stream' then
    return redis.error_reply('invalid settings or event already initialized')
end
local run = redis.call('INFO', 'server'):match('run_id:(%w+)')
if not run then return redis.error_reply('missing server identity') end
redis.call('ZADD', KEYS[6], ARGV[3], ARGV[4])
redis.call('HSET', settings, 'capacity', ARGV[1], 'startsAt', ARGV[2], 'endsAt', ARGV[3],
        'published', 0, 'acked', 0)
redis.call('SET', remaining, ARGV[1])
redis.call('SET', status, 'OPEN:' .. run)
return 'OPEN'
