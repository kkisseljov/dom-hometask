import vue from '@vitejs/plugin-vue';
import { defineConfig } from 'vitest/config';

export default defineConfig({
                                plugins: [ vue() ],
                                server: {
                                    proxy: { '/api/v1': 'http://127.0.0.1:8080' },
                                },
                                test: {
                                    environment: './test/domEnvironment.ts',
                                    environmentOptions: { jsdom: { url: 'http://localhost:5173' } },
                                    setupFiles: [ './test/setup.ts' ],
                                },
                            });
