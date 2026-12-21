module.exports = {
  apps: [
    {
      name: 'cc-ssh',
      script: './cc-ssh',
      args: 'serve --listen 0.0.0.0:2280 --data-dir ./data',
      cwd: __dirname,
      interpreter: 'none',
      autorestart: true,
      watch: false,
      max_restarts: 10,
      restart_delay: 3000,
      env: {
        CC_SSH_LISTEN: '0.0.0.0:2280',
        CC_SSH_DATA_DIR: './data',
      },
      out_file: './logs/cc-ssh-out.log',
      error_file: './logs/cc-ssh-err.log',
      merge_logs: true,
      time: true,
    },
  ],
};
