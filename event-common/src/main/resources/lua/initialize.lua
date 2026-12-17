local stream, marker = KEYS[1], KEYS[2]
local kind = redis.call('TYPE', stream).ok
if kind == 'none' and redis.call('EXISTS', marker) == 0 then
    redis.call('XGROUP', 'CREATE', stream, ARGV[1], '0-0', 'MKSTREAM')
    redis.call('SET', marker, ARGV[1])
    return 'READY'
end
if kind == 'stream' and redis.call('GET', marker) == ARGV[1] then
    for _, group in ipairs(redis.call('XINFO', 'GROUPS', stream)) do
        if group[2] == ARGV[1] then return 'READY' end
    end
end
return redis.error_reply('shared stream or group missing; recovery required')
