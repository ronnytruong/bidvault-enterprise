-- KEYS[1]: auction:meta:{auctionId}
-- KEYS[2]: auction:schedule:end
-- ARGV[1]: auctionId
-- ARGV[2]: status
-- ARGV[3]: current_price
-- ARGV[4]: step_price
-- ARGV[5]: start_price
-- ARGV[6]: winner_id (or empty string)
-- ARGV[7]: end_time_ms
-- ARGV[8]: meta_ttl_seconds

redis.call('HSET', KEYS[1],
    'status', ARGV[2],
    'current_price', ARGV[3],
    'step_price', ARGV[4],
    'start_price', ARGV[5],
    'winner_id', ARGV[6],
    'end_time_ms', ARGV[7])
redis.call('EXPIRE', KEYS[1], tonumber(ARGV[8]))

if ARGV[2] == 'ACTIVE' then
    redis.call('ZADD', KEYS[2], tonumber(ARGV[7]), ARGV[1])
else
    redis.call('ZREM', KEYS[2], ARGV[1])
end

return 'OK'
